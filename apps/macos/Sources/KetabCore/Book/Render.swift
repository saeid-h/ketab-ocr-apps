// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/render.py and toc.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the C# port in apps/windows); the renderer keeps each chunk as
// blocks (what export.py reads back out of the XHTML) and writes the XHTML from them. See NOTICE in the repository
// root.
import Foundation

public enum BlockKind: Sendable { case heading, paragraph, couplet, note, code, table, figure, ornament }

/// One piece of the book's text, in reading order.
public final class Block: @unchecked Sendable {
    public let kind: BlockKind
    public var text: String
    public let parts: [String]  // couplet: right half, left half
    public let rows: [[String]]  // table: rows of cells, right to left
    public let spans: [[[Int]]]  // table: (rowspan, colspan) of each cell
    public let src: String  // figure, ornament: assets/<file>
    public let caption: String
    public let anchor: String  // heading: its id in the chunk

    init(_ kind: BlockKind, text: String = "", parts: [String] = [], rows: [[String]] = [], spans: [[[Int]]] = [], src: String = "",
         caption: String = "", anchor: String = "") {
        self.kind = kind; self.text = text; self.parts = parts; self.rows = rows; self.spans = spans; self.src = src
        self.caption = caption; self.anchor = anchor
    }

    /// The block as the renderer's XHTML.
    func html() -> String {
        switch kind {
        case .paragraph: return "<p>\(Block.esc(text))</p>"
        case .note: return "<aside class=\"fn\">\(Block.esc(text))</aside>"
        case .heading: return "<h3 id=\"\(anchor)\">\(Block.esc(text))</h3>"
        case .couplet: return "<div class=\"beyt\"><span>\(Block.esc(parts[0]))</span><span>\(Block.esc(parts[1]))</span></div>"
        case .code: return "<pre>\(Block.esc(text))</pre>"
        case .table:
            let cap = caption.isEmpty ? "" : "<caption>\(Block.esc(caption))</caption>"
            let body = rows.enumerated().map { r, row in
                "<tr>" + row.enumerated().map { k, c in "<td\(span(r, k))>\(Block.esc(c))</td>" }.joined() + "</tr>"
            }.joined()
            return "<table>\(cap)\(body)</table>"
        case .ornament: return "<div class=\"orn\"><img src=\"\(src)\" alt=\"\"/></div>"
        case .figure:
            let cap = caption.isEmpty ? "" : "<figcaption>\(Block.esc(caption))</figcaption>"
            return "<figure><img src=\"\(src)\" alt=\"\(Block.esc(caption))\"/>\(cap)</figure>"
        }
    }

    func span(_ r: Int, _ k: Int) -> String {
        if r >= spans.count || k >= spans[r].count { return "" }
        let (rowspan, colspan) = (spans[r][k][0], spans[r][k][1])
        return (rowspan > 1 ? " rowspan=\"\(rowspan)\"" : "") + (colspan > 1 ? " colspan=\"\(colspan)\"" : "")
    }

    /// Python's html.escape.
    static func esc(_ s: String) -> String {
        var out = ""
        out.reserveCapacity(s.utf8.count)
        for c in s.unicodeScalars {
            switch c {
            case "&": out += "&amp;"
            case "<": out += "&lt;"
            case ">": out += "&gt;"
            case "\"": out += "&quot;"
            case "'": out += "&#x27;"
            default: out.unicodeScalars.append(c)
            }
        }
        return out
    }
}

public struct Heading: Sendable {
    let text: String
    let chunk: Int
    let anchor: String
}

/// Pages -> chunks of blocks, one chunk per page. A paragraph that runs over a page break stays one paragraph;
/// footnotes are placed after the paragraph they interrupt. Headings are collected for the table of contents.
final class BookRenderer {
    var headings: [Heading] = []
    var chunks: [[Block]] = []
    var para: [String] = []  // the open paragraph's lines
    var notes: [Block] = []  // the notes that interrupted it
    var source: String?

    static let noteStart = Rx("^[(\\[]?[0-9۰-۹٠-٩*]")
    static let termNote = Rx("^[^.:]{1,40}\\.\\s*[0-9۰-۹٠-٩]{1,3}\\s*:")  // "Limoge .۲: ..."
    static let noteInside = Rx("\\s(?=[^\\s.:]{2,40}\\s?\\.\\s*[0-9۰-۹٠-٩]{1,3}\\s*:)")  // a new note
    static let numberStart = Rx("^[0-9۰-۹٠-٩]")
    static let wordy = Rx(Geo.w + "{2,}")

    static let css = "body{direction:rtl;font-family:serif;line-height:1.8}"
        + " .beyt{display:flex;justify-content:space-between;margin:.2em 2em} .beyt span{width:45%;text-align:center}"
        + " figure{text-align:center} figure img{max-width:100%} .orn{text-align:center} .orn img{max-height:2em}"
        + " aside.fn{font-size:.85em;border-top:1px solid #999}"
        + " table{border-collapse:collapse;margin:auto} td{border:1px solid #888;padding:.2em .5em}"
        + " pre{direction:ltr;text-align:left;background:#f4f4f4;padding:.5em;white-space:pre-wrap}"

    func render(_ pages: [Page]) -> [[Block]] {
        for page in pages {
            let src = page.source?.pdf
            if !chunks.isEmpty && src != source { close() }  // a paragraph never runs from one file into the next
            source = src
            chunks.append(pageBlocks(page))
        }
        close()
        return chunks
    }

    func close() {
        let tail = flushParts()
        if !chunks.isEmpty { chunks[chunks.count - 1] += tail }
    }

    func flushParts() -> [Block] {
        var out: [Block] = []
        if !para.isEmpty { out.append(Block(.paragraph, text: para.joined(separator: " "))) }
        out += notes
        para.removeAll()
        notes.removeAll()
        return out
    }

    func pageBlocks(_ p: Page) -> [Block] {
        var out: [Block] = []
        let lines = p.lines
        var partner: [Int: Int] = [:]
        for x in p.pairs { partner[x.a] = x.b }
        for x in p.pairs { partner[x.b] = x.a }
        let inAsset = Set(p.assets.filter { ($0.label == "table" || $0.label == "picture") && !$0.text }.flatMap { a in
            lines.indices.filter { Geo.containsCenter(a.box.d, lines[$0].box.d) }
        })
        var captionOf: [Int: Int] = [:]
        for (k, a) in p.assets.enumerated() { for i in a.captionLines { captionOf[i] = k } }
        var pending = p.assets.indices.sortedBy { p.assets[$0].box[1] }
        var done = Set<Int>()
        var code: [String] = []  // program lines of the open code block
        func flush() { out += flushParts() }
        func closeCode() {
            if code.isEmpty { return }
            out.append(Block(.code, text: code.joined(separator: "\n")))
            code.removeAll()
        }
        for i in p.order {
            let line = lines[i]
            if done.contains(i) || inAsset.contains(i) || captionOf[i] != nil || Role.outOfFlow.contains(line.role) { continue }
            if line.role == .footnote {
                note(line)
                continue
            }
            // an asset goes in before the first line of running text below its top edge
            while let first = pending.first, p.assets[first].box[1] < line.box[1] {
                closeCode()
                flush()
                out += assetBlocks(p.assets[first], lines)
                pending.removeFirst()
            }
            if line.role == .code {
                flush()
                code.append(line.text)
                continue
            }
            closeCode()
            if line.role == .poetry, let b = partner[i] {
                flush()
                done.insert(i)
                done.insert(b)
                out.append(Block(.couplet, parts: [lines[i].text, lines[b].text]))
            } else if line.role == .heading {
                flush()
                let text = headingText(p, i, &done)
                let anchor = "h\(headings.count)"
                headings.append(Heading(text: text, chunk: chunks.count, anchor: anchor))
                out.append(Block(.heading, text: text, anchor: anchor))
            } else {
                if line.start || line.role == .caption { flush() }
                para.append(line.text)
            }
        }
        closeCode()
        if !pending.isEmpty {
            flush()
            for k in pending { out += assetBlocks(p.assets[k], lines) }
        } else if para.isEmpty {
            out += notes
            notes.removeAll()
        }
        return out
    }

    /// A footnote line opens a new note when it starts with a number or marker, or is indented; otherwise it continues
    /// the last note. A line can also hold the start of the next note ('Term .2: ...').
    func note(_ line: Line) {
        let parts = Self.noteInside.split(line.text).filter { !$0.trimmed.isEmpty }
        for (k, part) in parts.enumerated() {
            if k == 0 && !notes.isEmpty && !line.start && !Self.noteStart.isMatch(part) && !Self.termNote.isMatch(part) {
                notes[notes.count - 1].text += " " + part
            } else {
                notes.append(Block(.note, text: part.trimmed))
            }
        }
    }

    /// A heading that wraps onto the next line is one heading.
    func headingText(_ p: Page, _ i: Int, _ done: inout Set<Int>) -> String {
        var line = p.lines[i]
        var text = line.text
        for j in p.order.dropFirst(p.order.firstIndex(of: i)! + 1) {
            let next = p.lines[j]
            let h = Double(line.box[3] - line.box[1])
            let gap = Double(next.box[1] - line.box[3])
            if next.role != .heading || done.contains(j) || Self.numberStart.isMatch(next.text.trimmed) || !(-0.5 * h <= gap && gap < 0.8 * h) {
                break
            }
            text += " " + next.text
            done.insert(j)
            line = next
        }
        return text
    }

    func assetBlocks(_ a: Asset, _ lines: [Line]) -> [Block] {
        let caption = a.captionLines.map { lines[$0].text }.joined(separator: " ")
        if a.label == "table" && !a.cells.isEmpty { return [Block(.table, rows: a.cells, spans: a.spans, caption: caption)] }
        if a.label == "ornament" { return [Block(.ornament, src: "assets/\(a.file)")] }
        let figure = Block(.figure, src: "assets/\(a.file)", caption: caption)
        return a.text ? [figure] + figureText(a, lines).map { Block(.paragraph, text: $0) } : [figure]
    }

    /// The labels of a text picture: columns right to left, each top to bottom, one paragraph per box.
    func figureText(_ a: Asset, _ lines: [Line]) -> [String] {
        let ids = lines.indices.filter {
            lines[$0].role == .figureText && !a.captionLines.contains($0) && Geo.containsCenter(a.box.d, lines[$0].box.d)
        }
        let boxes = lines.map { $0.box.d }
        let hm = Geo.lineHeight(ids.map { boxes[$0] })
        var out: [String] = []
        for col in Rules.columns(ids, boxes, hm) {
            var prev: [Double]? = nil
            for i in col.sortedBy({ boxes[$0][1] }) {
                let b = boxes[i]
                if let p = prev, b[1] - p[3] < 0.6 * hm && min(b[2], p[2]) > max(b[0], p[0]) {
                    out[out.count - 1] += " " + lines[i].text
                } else {
                    out.append(lines[i].text)
                }
                prev = b
            }
        }
        return out.filter { Self.wordy.isMatch($0) }  // not a lone letter or mark from the drawing
    }
}

/// One table-of-contents entry: the chunk file and anchor, its text, its level (1..3).
public struct TocEntry: Sendable {
    let href: String
    let text: String
    let level: Int
}

/// Table of contents from the headings, nested by chapter words or section numbers.
enum Toc {
    static let persianLetter = Rx("[ء-يپچژکگی]")
    static let bareNumber = Rx.full("[0-9۰-۹٠-٩]{1,3}[.\\-]?")
    static let sectionNumber = Rx("^\\s*((?:[0-9۰-۹٠-٩]{1,2}\\s*[-\u{2013}.]\\s*){1,4})")
    static let chapterWord = Rx("^\\s*(باب|فصل|بخش|دفتر|جلد|کتاب)\\s")
    static let number = Rx("[0-9۰-۹٠-٩]{1,2}")
    static let latinNumber = Rx.full("[A-Za-z]?[0-9.,]+")
    static let latinWord = Rx("[A-Za-z]{3}")

    static func chunkFile(_ k: Int) -> String { String(format: "p%04d.xhtml", k) }

    /// Short headings only (a long 'heading' is usually a misread line); a list of pages when there are none.
    static func of(_ headings: [Heading], _ nChunks: Int) -> [TocEntry] {
        let repeats = headings.reduce(into: [String: Int]()) { $0[$1.text.trimmed, default: 0] += 1 }
        let keep = headings.filter { worthy($0.text.trimmed, repeats) }
        if keep.isEmpty { return (0..<nChunks).map { TocEntry(href: chunkFile($0), text: String($0 + 1), level: 1) } }
        let byChapter = keep.filter { chapterWord.isMatch($0.text.trimmed) }.count >= 2
        var out: [TocEntry] = []
        var seenChapter = false
        for h in keep {
            let t = h.text.trimmed
            let href = "\(chunkFile(h.chunk))#\(h.anchor)"
            let minor = bareNumber.isMatch(t) || ((repeats[t] ?? 0) >= 2 && t.len < 12)
            var level: Int
            if byChapter {  // "Chapter ..." headings are level 1, the rest go under them
                let isChapter = chapterWord.isMatch(t)
                level = isChapter || !seenChapter ? 1 : 2
                seenChapter = seenChapter || isChapter
            } else {
                if minor {
                    level = seenChapter ? 2 : 1
                } else if let numbered = sectionNumber.match(t) {
                    level = min(3, number.count(numbered[1] ?? ""))  // "1-2-3-" gives the depth
                } else {
                    level = 1
                }
                seenChapter = seenChapter || !minor
            }
            out.append(TocEntry(href: href, text: t, level: level))
        }
        return out
    }

    static func worthy(_ t: String, _ repeats: [String: Int]) -> Bool {
        if t.isEmpty || t.len > 120 { return false }
        if (repeats[t] ?? 0) >= 2 && t.len < 40 && (t.hasSuffix(":") || t.hasSuffix("\u{FF1A}")) { return false }  // labels
        if latinNumber.isMatch(t) { return false }
        return persianLetter.count(t) >= 2 || bareNumber.isMatch(t) || latinWord.isMatch(t)
    }

    /// Nested <ol>; a level never goes more than one step deeper than the one before.
    static func navHtml(_ entries: [TocEntry]) -> String {
        var s = "<ol>"
        var depth = 1
        for (k, e) in entries.enumerated() {
            let level = max(1, min(e.level, k > 0 ? depth + 1 : 1))
            while depth < level {
                s.removeLast("</li>".count)  // open a sub-list inside the previous item
                s += "<ol>"
                depth += 1
            }
            while depth > level {
                s += "</ol></li>"
                depth -= 1
            }
            s += "<li><a href=\"\(e.href)\">\(Block.esc(e.text))</a></li>"
        }
        while depth > 1 {
            s += "</ol></li>"
            depth -= 1
        }
        return s + "</ol>"
    }
}
