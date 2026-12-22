// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/page.py, roles.py and geometry.py (Apache-2.0,
// https://github.com/iw4p/ketab-ocr). Modified: ported from Python to Swift (by way of the C# port in apps/windows).
// See NOTICE in the repository root.
import Foundation

/// What a line is on the page.
public enum Role: String, Codable, Sendable, CaseIterable {
    case body, heading, header, pageNumber = "pagenum", footnote, poetry, caption, table, figureText = "figure_text", code, other

    /// Lines that never go into the running text.
    public static let outOfFlow: Set<Role> = [.header, .pageNumber, .figureText, .other, .table]
}

/// A text line of a page; compared by identity, like the Python objects.
public final class Line: Codable, @unchecked Sendable {
    public let box: [Int]
    public private(set) var text: String  // logical (reading) order
    public private(set) var visual: String  // left-to-right as printed, for the searchable PDF's text layer
    public var role: Role
    public var start: Bool  // starts a paragraph (or a heading, footnote, couplet)
    public let reader: String  // "english" when the English reader's text was kept
    public let confidence: Double?  // how sure the reader was; nil in pages saved before 0.3 (not in the reference)
    public private(set) var checked: Bool?  // true: the user looked at the line, and corrected it or not

    /// Below this mean letter confidence a line is marked for checking, in every app.
    public static let lowConfidence = 0.85

    public init(box: [Int], text: String, visual: String, role: Role = .body, start: Bool = false, reader: String = "ketab",
                confidence: Double? = nil) {
        self.box = box; self.text = text; self.visual = visual; self.role = role; self.start = start; self.reader = reader
        self.confidence = confidence
    }

    /// The user should look at this line: the reader was unsure, and it goes into the running text.
    public var unsure: Bool {
        checked != true && !text.isEmpty && (confidence ?? 1) < Self.lowConfidence && !Role.outOfFlow.contains(role)
    }

    /// The user looked at the line: `correction` is its text, right as it was or corrected.
    public func check(_ correction: String) {
        checked = true
        if correction == text { return }
        text = correction
        visual = reader == "english" ? correction : Bidi.visualLabel(correction)
    }

    enum CodingKeys: String, CodingKey { case box, text, visual, role, start, reader, confidence, checked }

    public required init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        box = try c.decode([Int].self, forKey: .box)
        text = try c.decode(String.self, forKey: .text)
        visual = try c.decode(String.self, forKey: .visual)
        role = try c.decode(Role.self, forKey: .role)
        start = try c.decode(Bool.self, forKey: .start)
        reader = try c.decodeIfPresent(String.self, forKey: .reader) ?? "ketab"
        confidence = try c.decodeIfPresent(Double.self, forKey: .confidence)
        checked = try c.decodeIfPresent(Bool.self, forKey: .checked)
    }
}

public final class Asset: Codable, @unchecked Sendable {
    public let label: String  // picture, table, formula, ornament
    public let box: [Int]
    public let file: String  // image file name inside the book's assets
    public let score: Double
    public var cells: [[String]] = []  // tables: rows of cells, right to left
    public var spans: [[[Int]]] = []  // tables: (rowspan, colspan) per cell (empty: all 1x1)
    public var captionLines: [Int] = []
    public let text: Bool  // a picture made mostly of text lines: its lines are output too

    public init(label: String, box: [Int], file: String, score: Double, text: Bool = false) {
        self.label = label; self.box = box; self.file = file; self.score = score; self.text = text
    }

    enum CodingKeys: String, CodingKey { case label, box, file, score, cells, spans, captionLines = "caption_lines", text }
}

/// Where a page came from (PDF pages only).
public struct Source: Codable, Sendable {
    public let pdf: String
    public let index: Int
    public let scale: Double
    public let hasText: Bool
    public let scan: Bool

    enum CodingKeys: String, CodingKey { case pdf, index, scale, hasText = "has_text", scan }
}

/// Two line indices: a couplet's (right half, left half), or a contents row's (title, page number).
public struct IntPair: Codable, Sendable, Equatable {
    public var a: Int
    public var b: Int
    public init(_ a: Int, _ b: Int) { self.a = a; self.b = b }

    public init(from decoder: Decoder) throws {
        var c = try decoder.unkeyedContainer()
        a = try c.decode(Int.self)
        b = try c.decode(Int.self)
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.unkeyedContainer()
        try c.encode(a)
        try c.encode(b)
    }
}

public final class Page: Codable, @unchecked Sendable {
    public let name: String
    public let width: Int
    public let height: Int
    public let lines: [Line]
    public let order: [Int]
    public var pairs: [IntPair]  // couplets: (right half, left half)
    public let assets: [Asset]
    public let source: Source?
    public let entries: [IntPair]  // contents rows: (title, page number)

    public init(name: String, width: Int, height: Int, lines: [Line], order: [Int], pairs: [IntPair], assets: [Asset],
                source: Source? = nil, entries: [IntPair] = []) {
        self.name = name; self.width = width; self.height = height; self.lines = lines; self.order = order
        self.pairs = pairs; self.assets = assets; self.source = source; self.entries = entries
    }

    enum CodingKeys: String, CodingKey { case name, width, height, lines, order, pairs, assets, source, entries }

    public required init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        name = try c.decode(String.self, forKey: .name)
        width = try c.decode(Int.self, forKey: .width)
        height = try c.decode(Int.self, forKey: .height)
        lines = try c.decode([Line].self, forKey: .lines)
        order = try c.decode([Int].self, forKey: .order)
        pairs = try c.decodeIfPresent([IntPair].self, forKey: .pairs) ?? []
        assets = try c.decode([Asset].self, forKey: .assets)
        source = try c.decodeIfPresent(Source.self, forKey: .source)
        entries = try c.decodeIfPresent([IntPair].self, forKey: .entries) ?? []
    }

    public func encode(to encoder: Encoder) throws {
        var c = encoder.container(keyedBy: CodingKeys.self)
        try c.encode(name, forKey: .name)
        try c.encode(width, forKey: .width)
        try c.encode(height, forKey: .height)
        try c.encode(lines, forKey: .lines)
        try c.encode(order, forKey: .order)
        try c.encode(pairs, forKey: .pairs)
        try c.encode(assets, forKey: .assets)
        try c.encode(source, forKey: .source)  // null when there is none, as Python writes it
        try c.encode(entries, forKey: .entries)
    }

    public static func load(_ url: URL) throws -> Page { try JSONDecoder().decode(Page.self, from: Data(contentsOf: url)) }

    public func json() throws -> Data { try JSONEncoder().encode(self) }
}

/// Geometry (geometry.py) and numpy helpers. A box is (x0, y0, x1, y1) in page pixels, y downwards.
enum Geo {
    static func containsCenter(_ outer: [Double], _ inner: [Double]) -> Bool {
        let cx = (inner[0] + inner[2]) / 2
        let cy = (inner[1] + inner[3]) / 2
        return outer[0] <= cx && cx <= outer[2] && outer[1] <= cy && cy <= outer[3]
    }

    static func area(_ b: [Double]) -> Double { max(0, b[2] - b[0]) * max(0, b[3] - b[1]) }

    static func iou(_ a: [Double], _ b: [Double]) -> Double {
        let w = max(0, min(a[2], b[2]) - max(a[0], b[0]))
        let h = max(0, min(a[3], b[3]) - max(a[1], b[1]))
        let inter = w * h
        let union = area(a) + area(b) - inter
        return union > 0 ? inter / union : 0
    }

    /// Typical text height: the median height of line-shaped boxes (at least 3x wider than tall), else of all.
    static func lineHeight(_ boxes: [[Double]]) -> Double {
        if boxes.isEmpty { return 0 }
        let tall = boxes.filter { $0[2] - $0[0] > 3 * ($0[3] - $0[1]) }.map { $0[3] - $0[1] }
        return median(tall.isEmpty ? boxes.map { $0[3] - $0[1] } : tall)
    }

    /// numpy's median.
    static func median(_ values: [Double]) -> Double { percentile(values, 50) }

    /// numpy's percentile (linear interpolation).
    static func percentile(_ values: [Double], _ q: Double) -> Double {
        precondition(!values.isEmpty, "no values")
        let a = values.sorted()
        let index = q / 100 * Double(a.count - 1)
        let lo = Int(index.rounded(.down))
        let hi = Int(index.rounded(.up))
        return a[lo] + (a[hi] - a[lo]) * (index - Double(lo))
    }

    // Python's \w, \W for str patterns (ICU's \w also counts marks and connector punctuation)
    static let w = "[\\p{L}\\p{N}_]"
    static let nw = "[^\\p{L}\\p{N}_]"

    /// Persian and Arabic-Indic digits as ASCII.
    static func toAscii(_ s: String) -> String {
        var v = String.UnicodeScalarView()
        for c in s.unicodeScalars {
            switch c.value {
            case 0x06F0...0x06F9: v.append(Unicode.Scalar(0x30 + c.value - 0x06F0)!)
            case 0x0660...0x0669: v.append(Unicode.Scalar(0x30 + c.value - 0x0660)!)
            default: v.append(c)
            }
        }
        return String(v)
    }
}

extension Array where Element == Int {
    var d: [Double] { map(Double.init) }
}

extension String {
    /// Length in code points, as Python's len().
    var len: Int { unicodeScalars.count }

    /// Python's str.strip().
    var trimmed: String { trimmingCharacters(in: .pythonWhitespace) }
}

extension Sequence {
    /// A stable sort by a key, like LINQ's OrderBy and Python's sorted(key=...).
    func sortedBy<K: Comparable>(_ key: (Element) -> K) -> [Element] { stableSorted(Array(self), by: key) }
}

/// Regular expressions (ICU) with the Python meanings the reference relies on: a full match, a match at the start, a
/// search anywhere.
struct Rx: @unchecked Sendable {
    let re: NSRegularExpression

    init(_ pattern: String, ignoreCase: Bool = false) {
        re = try! NSRegularExpression(pattern: pattern, options: ignoreCase ? [.caseInsensitive] : [])
    }

    /// A regex that only matches the whole string (Python's fullmatch).
    static func full(_ pattern: String, ignoreCase: Bool = false) -> Rx { Rx("\\A(?:\(pattern))\\z", ignoreCase: ignoreCase) }

    private func all(_ s: String) -> [NSTextCheckingResult] {
        re.matches(in: s, range: NSRange(s.startIndex..., in: s))
    }

    /// Python's re.search: is there a match anywhere?
    func isMatch(_ s: String) -> Bool { re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) != nil }

    /// The first match's groups (0 = the whole match; nil for a group that took no part), or nil.
    func match(_ s: String) -> [String?]? {
        guard let m = re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)) else { return nil }
        return groups(m, s)
    }

    /// Python's re.match: a match at the start of the string, or nil.
    func atStart(_ s: String) -> [String?]? {
        guard let m = re.firstMatch(in: s, range: NSRange(s.startIndex..., in: s)), m.range.location == 0 else { return nil }
        return groups(m, s)
    }

    private func groups(_ m: NSTextCheckingResult, _ s: String) -> [String?] {
        (0..<m.numberOfRanges).map { k in Range(m.range(at: k), in: s).map { String(s[$0]) } }
    }

    /// Every match's text.
    func matches(_ s: String) -> [String] { all(s).compactMap { Range($0.range, in: s).map { String(s[$0]) } } }

    func count(_ s: String) -> Int { re.numberOfMatches(in: s, range: NSRange(s.startIndex..., in: s)) }

    /// Matches as (range, groups), for code that also needs the text between them.
    func ranges(_ s: String) -> [(Range<String.Index>, [String?])] {
        all(s).compactMap { m in Range(m.range, in: s).map { ($0, groups(m, s)) } }
    }

    func replace(_ s: String, _ with: ([String?]) -> String) -> String {
        var out = ""
        var pos = s.startIndex
        for (r, g) in ranges(s) {
            out += s[pos..<r.lowerBound]
            out += with(g)
            pos = r.upperBound
        }
        return out + s[pos...]
    }

    func replace(_ s: String, _ with: String) -> String { replace(s) { _ in with } }

    /// Python's re.split (without groups in the pattern).
    func split(_ s: String) -> [String] {
        var out: [String] = []
        var pos = s.startIndex
        for (r, _) in ranges(s) {
            out.append(String(s[pos..<r.lowerBound]))
            pos = r.upperBound
        }
        out.append(String(s[pos...]))
        return out
    }
}
