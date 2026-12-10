// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/book_rules.py (Apache-2.0, https://github.com/iw4p/ketab-ocr);
// SequenceMatcher follows CPython's difflib (PSF licence). Modified: ported from Python to Swift (by way of the C#
// port in apps/windows). See NOTICE in the repository root.
import Foundation

/// Book-level role fixes: what one page can't tell but the whole book can (a header repeated on many pages, the
/// book's footnote style, a verse book's section titles, a scanner's stamp, numbered sections).
public enum BookRules {
    static let persian = Rx("[ء-يپچژکگی]")
    static let dash = "_ـ=\\-\u{2013}\u{2014}"
    static let numberLine = Rx.full("^(?:\(Geo.nw)|[\(dash)])*[0-9۰-۹٠-٩]{1,4}(?:\(Geo.nw)|[\(dash)])*$")
    static let sectionNumber = Rx.full("^(?:\(Geo.nw)|[_ـ\\-\u{2013}\u{2014}])*([0-9۰-۹٠-٩]{1,3})(?:\(Geo.nw)|[_ـ\\-\u{2013}\u{2014}])*$")
    static let englishNote = Rx("^[A-Za-z\"'\u{201D}\u{201C}(].*[-\u{2013}\u{2014}]\\s*[0-9۰-۹٠-٩.]{1,4}\\s*$|^\\s*[0-9۰-۹٠-٩]{1,4}\\s*[-\u{2013}\u{2014}]\\s*[A-Za-z]")
    // who made this copy: scanner, publisher, translator, editor... and web addresses. Never a heading.
    static let credit = Rx("^\(Geo.nw)*(scanned\\s+by|اسکن|ناشر|انتشارات|نشر\\s|ترجمه|ترجمهٔ|مترجم|گردآوری|تألیف|تالیف|نوشته|نوشتهٔ|ویراستار|ویرایش|"
        + "به\\s*کوشش|حروفچینی|صفحه\\s*آرایی|طراح|لیتوگرافی|شابک|تیراژ|چاپ\\s*(اول|دوم|سوم|:))", ignoreCase: true)
    static let digit = Rx("[0-9۰-۹٠-٩]")
    static let web = Rx("www\\.|https?://|\\.(com|ir|org|net)\\b|@\(Geo.w)", ignoreCase: true)
    static let latin = Rx("[A-Za-z]")
    static let notKey = Rx("[0-9۰-۹٠-٩\\s]|\(Geo.nw)")
    // letters that differ only by their dots look alike to the reader: the same running header misread on different
    // pages keeps its dotless skeleton
    static let skeletonMap: [Unicode.Scalar: Unicode.Scalar] = {
        var map: [Unicode.Scalar: Unicode.Scalar] = [:]
        let groups: [(String, Unicode.Scalar)] = [
            ("بپتثنیيئى", "ٮ"), ("جچحخ", "ح"), ("دذ", "د"), ("رزژ", "ر"), ("سش", "س"), ("صض", "ص"), ("طظ", "ط"),
            ("عغ", "ع"), ("فق", "ف"), ("کكگ", "ک"), ("آأإ", "ا"),
        ]
        for (from, to) in groups { for c in from.unicodeScalars { map[c] = to } }
        return map
    }()

    static func skeleton(_ s: String) -> String {
        var v = String.UnicodeScalarView()
        for c in s.unicodeScalars { v.append(skeletonMap[c] ?? c) }
        return String(v)
    }

    /// Text without digits, spaces and punctuation: the same running header on two pages gives the same key.
    static func lettersKey(_ text: String) -> String { notKey.replace(text, "") }

    public static func fixBook(_ pages: [Page]) {
        fixRoles(pages)
        markCredits(pages)
        markRunningHeaders(pages)
        markSectionNumbers(pages)
        for p in pages { p.pairs = p.pairs.filter { p.lines[$0.a].role == .poetry && p.lines[$0.b].role == .poetry } }
    }

    static func inEntry(_ p: Page) -> Set<Int> { Set(p.entries.flatMap { [$0.a, $0.b] }) }

    static func countsOf(_ keys: [String]) -> [String: Int] { keys.reduce(into: [:]) { $0[$1, default: 0] += 1 } }

    /// Page numbers at the page edge, 'English term - number' footnotes, poetry with Latin or digits is not verse, and
    /// a verse book's short lines between couplets are section titles (or running headers).
    static func fixRoles(_ pages: [Page]) {
        let lines = pages.flatMap(\.lines)
        let verseBook = Double(lines.filter { $0.role == .poetry }.count) >= 0.5 * Double(max(1, lines.count))
        let topKeys = countsOf(pages.flatMap { p in
            Array(Set(p.lines.filter { Double($0.box[1]) / Double(p.height) < 0.16 }.map { lettersKey($0.text) }))
        })
        let englishNotes = lines.filter { $0.role == .footnote && englishNote.isMatch($0.text) }.count >= 3
        for p in pages {
            let entry = inEntry(p)
            for (i, line) in p.lines.enumerated() where !entry.contains(i) {
                let t = line.text.trimmed
                let y0 = Double(line.box[1]) / Double(p.height)
                let y1 = Double(line.box[3]) / Double(p.height)
                if [.footnote, .body, .other, .caption, .heading].contains(line.role) && numberLine.isMatch(t) && (y1 > 0.88 || y0 < 0.08) {
                    line.role = .pageNumber
                } else if englishNotes && [.body, .poetry, .other].contains(line.role) && y0 > 0.6 && englishNote.isMatch(t) {
                    line.role = .footnote
                } else if line.role == .poetry && (latin.isMatch(t) || digitShare(t) >= 0.3) {
                    line.role = .body
                }
            }
            if !verseBook { continue }
            for (i, line) in p.lines.enumerated() {
                let t = line.text.trimmed
                let narrow = Double(line.box[2] - line.box[0]) / Double(p.width) < 0.45
                if line.role == .body && !entry.contains(i) && persian.count(t) >= 3 && !t.contains("*") && narrow && t.len < 60 {
                    line.role = (topKeys[lettersKey(t)] ?? 0) >= 3 && Double(line.box[1]) / Double(p.height) < 0.16 ? .header : .heading
                }
            }
        }
    }

    static func isCredit(_ text: String) -> Bool {
        let t = text.trimmed
        return t.len < 60 && (credit.atStart(t) != nil || web.isMatch(t))
    }

    /// Credit lines are never headings; one that repeats on several pages is a stamp or watermark and is dropped.
    static func markCredits(_ pages: [Page]) {
        let repeats = countsOf(pages.flatMap { p in Array(Set(p.lines.filter { isCredit($0.text) }.map { lettersKey($0.text) })) })
        for p in pages {
            for line in p.lines {
                if !isCredit(line.text) || [.header, .pageNumber, .other].contains(line.role) { continue }
                if (repeats[lettersKey(line.text)] ?? 0) >= 2 {
                    line.role = .other
                    for other in p.lines where [.heading, .figureText].contains(other.role) && touches(other, line) { other.role = .other }
                } else if line.role == .heading {
                    line.role = .body
                    line.start = true
                }
            }
        }
    }

    /// Lines that read alike once dots are ignored.
    final class Cluster {
        let skeleton: String
        var lines: [Line] = []
        var pages: [Int] = []
        init(_ skeleton: String) { self.skeleton = skeleton }

        func matches(_ key: String) -> Bool {
            let m = SequenceMatcher(key, skeleton)
            return m.realQuickRatio() >= 0.75 && m.ratio() >= 0.75
        }
    }

    /// Short lines at the top or bottom of the page that repeat (give or take misread dots) on >= minPages pages are
    /// running headers or footers.
    static func markRunningHeaders(_ pages: [Page], minPages: Int = 3) {
        var clusters: [Cluster] = []
        var away: [String] = []  // short lines inside the page
        for (k, p) in pages.enumerated() {
            let (top, bottom, h) = edgeRows(p)
            let entry = inEntry(p)
            for (i, line) in p.lines.enumerated() {
                let key = skeleton(lettersKey(line.text))
                if key.len < 2 || line.text.len > 60 || Double(line.box[2] - line.box[0]) > 0.6 * Double(p.width) || entry.contains(i) {
                    continue
                }
                // running heads are set small: a chapter title opening the page is taller than the text
                let id = ObjectIdentifier(line)
                if (!top.contains(id) && !bottom.contains(id)) || Double(line.box[3] - line.box[1]) > 1.4 * h {
                    away.append(key)
                } else if line.role != .poetry {
                    let cluster = clusters.first { $0.matches(key) } ?? {
                        let c = Cluster(key)
                        clusters.append(c)
                        return c
                    }()
                    cluster.lines.append(line)
                    cluster.pages.append(k)
                }
            }
        }
        for c in clusters {
            if Set(c.pages).count < minPages { continue }
            if !c.lines.contains(where: { $0.role == .header }) && 3 * away.filter(c.matches).count >= c.lines.count { continue }
            for (n, x) in c.lines.enumerated() {
                // the chapter title on the chapter's first page comes before the headers that repeat it
                let opensChapter = n == 0 && x.role == .heading && c.pages[1] > c.pages[0] && !digit.isMatch(x.text)
                if [.body, .heading, .other, .caption].contains(x.role) && !opensChapter { x.role = .header }
            }
        }
    }

    /// Sections that open with a bare number on its own line are headings, once the numbers go up through the book.
    static func markSectionNumbers(_ pages: [Page]) {
        var found: [(number: Int, line: Line)] = []
        for p in pages {
            let entry = inEntry(p)
            let (_, bottom, _) = edgeRows(p)
            var heights = p.lines.filter { $0.role == .body }.map { Double($0.box[3] - $0.box[1]) }.sorted()
            if heights.isEmpty { heights = [1] }
            let h = heights[heights.count / 2]
            for (i, line) in p.lines.enumerated() {
                guard let m = sectionNumber.match(line.text), !entry.contains(i), !bottom.contains(ObjectIdentifier(line)),
                      [.body, .heading].contains(line.role), Double(line.box[2] - line.box[0]) < 3 * h, setApart(p, line, h) else { continue }
                found.append((Int(Geo.toAscii(m[1]!))!, line))
            }
        }
        let rising = zip(found, found.dropFirst()).filter { $0.1.number > $0.0.number }.count
        if found.count < 2 || Double(rising) < 0.5 * Double(found.count - 1) { return }
        for (_, line) in found {
            line.role = .heading
            line.start = true
        }
    }

    /// The lines with no text above them, and those with no text below them, in their own column; and the typical
    /// line height. By identity.
    static func edgeRows(_ p: Page) -> (Set<ObjectIdentifier>, Set<ObjectIdentifier>, Double) {
        if p.lines.isEmpty { return ([], [], 1) }
        let heights = p.lines.map { Double($0.box[3] - $0.box[1]) }.sorted()
        let h = heights[heights.count / 2]
        func over(_ a: Line, _ b: Line) -> Bool {  // b is above a, in the same column
            let overlap = min(a.box[2], b.box[2]) - max(a.box[0], b.box[0])
            return overlap > 0 && Double(b.box[3]) <= Double(a.box[1]) + 0.3 * h
        }
        let first = Set(p.lines.filter { a in !p.lines.contains { b in b !== a && over(a, b) } }.map(ObjectIdentifier.init))
        let last = Set(p.lines.filter { b in !p.lines.contains { a in a !== b && over(a, b) } }.map(ObjectIdentifier.init))
        return (first, last, h)
    }

    /// No running text right above or below the line (within half a line height); a heading next to it is fine.
    static func setApart(_ p: Page, _ line: Line, _ h: Double) -> Bool {
        for other in p.lines where other !== line && [.body, .poetry, .footnote].contains(other.role) {
            let overlap = Double(min(line.box[2], other.box[2]) - max(line.box[0], other.box[0]))
            let gap = Double(max(other.box[1] - line.box[3], line.box[1] - other.box[3]))
            if overlap > -2 * h && gap < 0.5 * h { return false }
        }
        return true
    }

    static func touches(_ a: Line, _ b: Line) -> Bool {
        let h = Double(max(a.box[3] - a.box[1], b.box[3] - b.box[1]))
        let overlap = min(a.box[2], b.box[2]) - max(a.box[0], b.box[0])
        let gap = Double(max(a.box[1] - b.box[3], b.box[1] - a.box[3]))
        return overlap > 0 && gap < 0.5 * h
    }

    static func digitShare(_ text: String) -> Double {
        Double(digit.count(text)) / Double(max(1, text.replacingOccurrences(of: " ", with: "").len))
    }
}

/// CPython's difflib.SequenceMatcher on code points (no junk; autojunk only matters for 200+ characters, and keys
/// here are short).
public struct SequenceMatcher {
    let a: [Unicode.Scalar]
    let b: [Unicode.Scalar]
    let b2j: [Unicode.Scalar: [Int]]

    public init(_ a: String, _ b: String) {
        self.a = Array(a.unicodeScalars)
        self.b = Array(b.unicodeScalars)
        var map: [Unicode.Scalar: [Int]] = [:]
        for (j, c) in self.b.enumerated() { map[c, default: []].append(j) }
        b2j = map
    }

    public func realQuickRatio() -> Double { Self.ratio(min(a.count, b.count), a.count + b.count) }

    public func ratio() -> Double {
        var matches = 0
        var queue = [(0, a.count, 0, b.count)]
        while let (alo, ahi, blo, bhi) = queue.popLast() {
            let (i, j, k) = longestMatch(alo, ahi, blo, bhi)
            if k <= 0 { continue }
            matches += k
            if alo < i && blo < j { queue.append((alo, i, blo, j)) }
            if i + k < ahi && j + k < bhi { queue.append((i + k, ahi, j + k, bhi)) }
        }
        return Self.ratio(matches, a.count + b.count)
    }

    static func ratio(_ matches: Int, _ length: Int) -> Double { length > 0 ? 2 * Double(matches) / Double(length) : 1 }

    func longestMatch(_ alo: Int, _ ahi: Int, _ blo: Int, _ bhi: Int) -> (Int, Int, Int) {
        var besti = alo, bestj = blo, bestSize = 0
        var j2len: [Int: Int] = [:]
        for i in alo..<max(alo, ahi) {
            var next: [Int: Int] = [:]
            for j in b2j[a[i]] ?? [] {
                if j < blo { continue }
                if j >= bhi { break }
                let k = (j2len[j - 1] ?? 0) + 1
                next[j] = k
                if k > bestSize {
                    besti = i - k + 1
                    bestj = j - k + 1
                    bestSize = k
                }
            }
            j2len = next
        }
        return (besti, bestj, bestSize)
    }
}
