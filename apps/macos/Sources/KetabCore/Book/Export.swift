// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/export.py and epub.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the C# port in apps/windows); plain text added. See NOTICE in the
// repository root.
import Foundation

/// The book's text, ready to write: chunks of blocks (one per page), the table of contents, the title.
public final class BookText: @unchecked Sendable {
    public let title: String
    let chunks: [[Block]]
    let toc: [TocEntry]

    init(title: String, chunks: [[Block]], toc: [TocEntry]) { self.title = title; self.chunks = chunks; self.toc = toc }

    var blocks: [Block] { chunks.flatMap { $0 } }

    /// Heading anchor -> level (1..3) as in the table of contents; headings left out of it are level 3.
    func levels() -> [String: Int] {
        var levels: [String: Int] = [:]
        for e in toc { if let hash = e.href.firstIndex(of: "#") { levels[String(e.href[e.href.index(after: hash)...])] = e.level } }
        return levels
    }

    /// Book-level fixes, then the text (pages must be in book order).
    public static func of(_ pages: [Page], title: String) -> BookText {
        BookRules.fixBook(pages)
        let renderer = BookRenderer()
        let chunks = renderer.render(pages)
        return BookText(title: title, chunks: chunks, toc: Toc.of(renderer.headings, chunks.count))
    }
}

/// One position of a table's full grid.
struct Slot { let text: String; let cell: Int; let top: Bool; let left: Bool; let rows: Int }

enum Grid {
    /// Rows of cells with spans -> the full grid, right to left (an empty slot where no cell reaches).
    static func of(_ rows: [[String]], _ spans: [[[Int]]]) -> [[Slot]] {
        var out: [[Int]: Slot] = [:]
        var n = 0
        for (r, row) in rows.enumerated() {
            var c = 0
            for (k, text) in row.enumerated() {
                while out[[r, c]] != nil { c += 1 }
                let s: [Int]? = r < spans.count && k < spans[r].count ? spans[r][k] : nil
                let rowspan = s?[0] ?? 1
                let colspan = s?[1] ?? 1
                for dr in 0..<rowspan {
                    for dc in 0..<colspan { out[[r + dr, c + dc]] = Slot(text: text, cell: n, top: dr == 0, left: dc == 0, rows: rowspan) }
                }
                n += 1
                c += colspan
            }
        }
        if out.isEmpty { return [] }
        let height = out.keys.map { $0[0] }.max()! + 1
        let width = out.keys.map { $0[1] }.max()! + 1
        var blank = n
        return (0..<height).map { r in
            (0..<width).map { c in
                if let slot = out[[r, c]] { return slot }
                defer { blank += 1 }
                return Slot(text: "", cell: blank, top: true, left: true, rows: 1)
            }
        }
    }
}

// MARK: - Markdown and plain text

public enum Markdown {
    static let special = Rx("([\\\\`*_\\[\\]<>|])")
    static let blockStart = Rx("^(\\s*)([#>+\\-=]|[0-9]+[.)])")  // Markdown counts ASCII digits only
    static let space = Rx("[\\s\u{00A0}\u{2000}-\u{200A}\u{2028}\u{2029}\u{202F}\u{205F}\u{3000}]+")

    static func words(_ text: String) -> String { space.split(text).filter { !$0.isEmpty }.joined(separator: " ") }

    static func md(_ text: String) -> String {
        let t = special.replace(words(text)) { "\\" + ($0[1] ?? "") }
        return blockStart.replace(t) { ($0[1] ?? "") + "\\" + ($0[2] ?? "") }
    }

    public static func of(_ book: BookText) -> String {
        let levels = book.levels()
        var out: [String] = []
        if !book.title.isEmpty { out.append("# \(md(book.title))") }
        for b in book.blocks {
            switch b.kind {
            case .heading: out.append(String(repeating: "#", count: 1 + (levels[b.anchor] ?? 3)) + " " + md(b.text))
            case .paragraph: out.append(md(b.text))
            case .couplet: out.append(b.parts.map(md).joined(separator: "  \n"))  // one hemistich per line
            case .note: out.append("> " + md(b.text))
            case .code:
                let fence = b.text.contains("```") ? "````" : "```"
                out.append("\(fence)\n\(b.text)\n\(fence)")
            case .table where !b.rows.isEmpty:  // no merged cells in Markdown: a merged cell's text once
                let rows = Grid.of(b.rows, b.spans).map { $0.map { $0.top && $0.left ? md($0.text) : "" } }
                let width = rows.map(\.count).max()!
                var table = ["| " + rows[0].joined(separator: " | ") + " |", "|" + String(repeating: " --- |", count: width)]
                table += rows.dropFirst().map { "| " + $0.joined(separator: " | ") + " |" }
                if !b.caption.isEmpty { out.append(md(b.caption)) }
                out.append(table.joined(separator: "\n"))
            case .figure: out.append("![\(md(b.caption))](\(b.src))" + (b.caption.isEmpty ? "" : "\n\n\(md(b.caption))"))
            case .ornament: out.append("* * *")
            case .table: break
            }
        }
        return out.filter { !$0.trimmed.isEmpty }.joined(separator: "\n\n") + "\n"
    }

    /// Plain text: paragraphs and headings separated by blank lines, a couplet's halves on two lines, table rows with
    /// their cells separated by tabs; pictures are left out (their captions stay).
    public static func text(_ book: BookText) -> String {
        var out: [String] = []
        if !book.title.isEmpty { out.append(book.title) }
        for b in book.blocks {
            switch b.kind {
            case .heading, .paragraph, .note, .code: out.append(b.text)
            case .couplet: out.append(b.parts.joined(separator: "\n"))
            case .table: out.append(([b.caption].filter { !$0.isEmpty } + b.rows.map { $0.joined(separator: "\t") }).joined(separator: "\n"))
            case .figure where !b.caption.isEmpty: out.append(b.caption)
            default: break
            }
        }
        return out.filter { !$0.trimmed.isEmpty }.joined(separator: "\n\n") + "\n"
    }
}

// MARK: - zip

/// CRC-32 (the zip and PNG one).
enum Crc32 {
    static let table: [UInt32] = (0..<256).map { n in
        var c = UInt32(n)
        for _ in 0..<8 { c = c & 1 != 0 ? 0xEDB8_8320 ^ (c >> 1) : c >> 1 }
        return c
    }

    static func of(_ data: Data) -> UInt32 {
        var c: UInt32 = 0xFFFF_FFFF
        for b in data { c = table[Int((c ^ UInt32(b)) & 0xFF)] ^ (c >> 8) }
        return c ^ 0xFFFF_FFFF
    }
}

/// Raw DEFLATE (Apple's "zlib" compression is RFC 1951 without a header), and the zlib stream PDF's FlateDecode reads.
enum Deflate {
    static func raw(_ data: Data) -> Data {
        (try? (data as NSData).compressed(using: .zlib) as Data) ?? Data()
    }

    static func zlib(_ data: Data) -> Data {
        var a: UInt32 = 1, b: UInt32 = 0
        for byte in data {
            a = (a + UInt32(byte)) % 65521
            b = (b + a) % 65521
        }
        let adler = (b << 16) | a
        var out = Data([0x78, 0x9C])
        out += raw(data)
        out += Data([UInt8(adler >> 24), UInt8((adler >> 16) & 0xFF), UInt8((adler >> 8) & 0xFF), UInt8(adler & 0xFF)])
        return out
    }
}

/// A zip file written in one go; `stored` entries are not compressed (an EPUB's mimetype must be).
final class Zip {
    private var out = Data()
    private var central = Data()
    private var count = 0
    private let time: UInt16
    private let date: UInt16

    init() {
        let c = Calendar(identifier: .gregorian).dateComponents(in: .current, from: Date())
        time = UInt16((c.hour! << 11) | (c.minute! << 5) | (c.second! / 2))
        date = UInt16(((c.year! - 1980) << 9) | (c.month! << 5) | c.day!)
    }

    private static func le16(_ v: Int) -> Data { Data([UInt8(v & 0xFF), UInt8((v >> 8) & 0xFF)]) }
    private static func le32(_ v: UInt32) -> Data { Data([UInt8(v & 0xFF), UInt8((v >> 8) & 0xFF), UInt8((v >> 16) & 0xFF), UInt8(v >> 24)]) }

    func put(_ name: String, _ data: Data, stored: Bool = false) {
        let packed = stored ? data : Deflate.raw(data)
        let useStored = stored || packed.count >= data.count
        let body = useStored ? data : packed
        let method = useStored ? 0 : 8
        let crc = Crc32.of(data)
        let nameBytes = Data(name.utf8)
        let offset = UInt32(out.count)
        func common() -> Data {
            var h = Zip.le16(20) + Zip.le16(0x0800)  // version 2.0; names are UTF-8
            h += Zip.le16(method) + Zip.le16(Int(time)) + Zip.le16(Int(date))
            h += Zip.le32(crc) + Zip.le32(UInt32(body.count)) + Zip.le32(UInt32(data.count))
            h += Zip.le16(nameBytes.count) + Zip.le16(0)
            return h
        }
        out += Zip.le32(0x0403_4B50) + common() + nameBytes + body
        central += Zip.le32(0x0201_4B50) + Zip.le16(20) + common()
        central += Zip.le16(0) + Zip.le16(0) + Zip.le16(0) + Zip.le32(0) + Zip.le32(offset) + nameBytes
        count += 1
    }

    func put(_ name: String, _ text: String, stored: Bool = false) { put(name, Data(text.utf8), stored: stored) }

    func finish() -> Data {
        let start = UInt32(out.count)
        var end = Zip.le32(0x0605_4B50) + Zip.le16(0) + Zip.le16(0) + Zip.le16(count) + Zip.le16(count)
        end += Zip.le32(UInt32(central.count)) + Zip.le32(start) + Zip.le16(0)
        return out + central + end
    }

    static func utcNow() -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd'T'HH:mm:ss'Z'"
        return f.string(from: Date())
    }
}

// MARK: - EPUB

/// EPUB 3: one XHTML file per page chunk, a nested table of contents, right-to-left page progression.
public enum Epub {
    /// `assets`: image file name -> PNG bytes (referenced as assets/<name> in the chunks).
    public static func data(_ book: BookText, assets: [String: Data]) -> Data {
        var items = ""
        var spine = ""
        let z = Zip()
        z.put("mimetype", "application/epub+zip", stored: true)  // must be first, uncompressed
        z.put("META-INF/container.xml",
              "<?xml version=\"1.0\"?><container version=\"1.0\" xmlns=\"urn:oasis:names:tc:opendocument:xmlns:container\"><rootfiles>"
                  + "<rootfile full-path=\"OEBPS/content.opf\" media-type=\"application/oebps-package+xml\"/></rootfiles></container>")
        for (k, chunk) in book.chunks.enumerated() {
            let file = Toc.chunkFile(k)
            z.put("OEBPS/\(file)",
                  "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xml:lang=\"fa\" dir=\"rtl\">"
                      + "<head><title>\(k + 1)</title><link rel=\"stylesheet\" href=\"style.css\"/></head><body>"
                      + chunk.map { $0.html() }.joined(separator: "\n") + "</body></html>")
            items += "<item id=\"p\(k)\" href=\"\(file)\" media-type=\"application/xhtml+xml\"/>"
            spine += "<itemref idref=\"p\(k)\"/>"
        }
        for (k, name) in assets.keys.sorted().enumerated() {
            z.put("OEBPS/assets/\(name)", assets[name]!)
            items += "<item id=\"a\(k)\" href=\"assets/\(Block.esc(name))\" media-type=\"image/png\"/>"
        }
        z.put("OEBPS/style.css", BookRenderer.css)
        z.put("OEBPS/nav.xhtml",
              "<?xml version=\"1.0\" encoding=\"utf-8\"?><html xmlns=\"http://www.w3.org/1999/xhtml\" xmlns:epub=\"http://www.idpf.org/2007/ops\">"
                  + "<head><title>\(Block.esc(book.title))</title></head><body><nav epub:type=\"toc\">\(Toc.navHtml(book.toc))</nav></body></html>")
        z.put("OEBPS/content.opf",
              "<?xml version=\"1.0\" encoding=\"utf-8\"?><package xmlns=\"http://www.idpf.org/2007/opf\" version=\"3.0\" unique-identifier=\"id\">"
                  + "<metadata xmlns:dc=\"http://purl.org/dc/elements/1.1/\"><dc:identifier id=\"id\">urn:uuid:\(UUID().uuidString.lowercased())</dc:identifier>"
                  + "<dc:title>\(Block.esc(book.title))</dc:title><dc:language>fa</dc:language>"
                  + "<meta property=\"dcterms:modified\">\(Zip.utcNow())</meta></metadata>"
                  + "<manifest><item id=\"nav\" href=\"nav.xhtml\" media-type=\"application/xhtml+xml\" properties=\"nav\"/>"
                  + "<item id=\"css\" href=\"style.css\" media-type=\"text/css\"/>\(items)</manifest>"
                  + "<spine page-progression-direction=\"rtl\">\(spine)</spine></package>")
        return z.finish()
    }
}

// MARK: - Word

/// The book as a Word document: plain WordprocessingML, right-to-left paragraphs and tables, Latin runs left to right,
/// headings that nest like the table of contents, couplets as a two-column table without borders.
public enum Docx {
    static let wNs = "xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\" "
        + "xmlns:r=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships\" "
        + "xmlns:wp=\"http://schemas.openxmlformats.org/drawingml/2006/wordprocessingDrawing\" "
        + "xmlns:a=\"http://schemas.openxmlformats.org/drawingml/2006/main\" "
        + "xmlns:pic=\"http://schemas.openxmlformats.org/drawingml/2006/picture\""
    static let font = "Times New Roman"  // has Persian letters on Windows and macOS
    static let latin = Rx("[A-Za-z](?:[A-Za-z0-9 .,:;'\"()\\-/&%+=?!]*[A-Za-z0-9)%.])?")
    static let badXml = Rx("[\\x{00}-\\x{08}\\x{0b}\\x{0c}\\x{0e}-\\x{1f}\\x{FFFE}\\x{FFFF}]")
    static let emuPerPixel = 914400.0 / 200  // crops are rendered at about 200 dpi
    static let textWidthEmu = Int(6.2 * 914400)  // A4 with 1-inch margins

    static func x(_ text: String) -> String {
        badXml.replace(text, "").replacingOccurrences(of: "&", with: "&amp;").replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;").replacingOccurrences(of: "\"", with: "&quot;")
    }

    /// Runs of the text: Latin stretches left to right, the rest right to left.
    static func runs(_ text: String, rtl: Bool = true) -> String {
        func run(_ t: Substring, _ rightToLeft: Bool) -> String {
            "<w:r>\(rightToLeft ? "<w:rPr><w:rtl/></w:rPr>" : "")<w:t xml:space=\"preserve\">\(x(String(t)))</w:t></w:r>"
        }
        if !rtl { return run(text[...], false) }
        var out = ""
        var pos = text.startIndex
        for (r, _) in latin.ranges(text) {
            if r.lowerBound > pos { out += run(text[pos..<r.lowerBound], true) }
            out += run(text[r], false)
            pos = r.upperBound
        }
        if pos < text.endIndex { out += run(text[pos...], true) }
        return out
    }

    static func para(_ text: String, _ style: String? = nil, rtl: Bool = true, extra: String = "") -> String {
        let ppr = (style.map { "<w:pStyle w:val=\"\($0)\"/>" } ?? "") + extra
        return "<w:p>\(ppr.isEmpty ? "" : "<w:pPr>\(ppr)</w:pPr>")\(runs(text, rtl: rtl))</w:p>"
    }

    static func cell(_ content: String, _ width: Int, _ merge: String = "") -> String {
        "<w:tc><w:tcPr><w:tcW w:w=\"\(width)\" w:type=\"dxa\"/>\(merge)</w:tcPr>\(content)</w:tc>"
    }

    static func table(_ rows: [[String]], borders: Bool, cellStyle: String?, spans: [[[Int]]] = []) -> String {
        let full = Grid.of(rows, spans)
        let width = full.map(\.count).max()!
        let total = 9000  // twentieths of a point: the A4 text width
        let col = total / width
        let tblBorders = borders
            ? ["top", "left", "bottom", "right", "insideH", "insideV"].map { "<w:\($0) w:val=\"single\" w:sz=\"4\" w:space=\"0\" w:color=\"888888\"/>" }.joined()
            : ""
        var out = "<w:tbl><w:tblPr><w:bidiVisual/><w:tblW w:w=\"\(total)\" w:type=\"dxa\"/><w:jc w:val=\"center\"/>"
            + "<w:tblBorders>\(tblBorders)</w:tblBorders><w:tblLayout w:type=\"fixed\"/></w:tblPr>"
            + "<w:tblGrid>\(String(repeating: "<w:gridCol w:w=\"\(col)\"/>", count: width))</w:tblGrid>"
        for r in full {
            out += "<w:tr>"
            var c = 0
            while c < r.count {
                let slot = r[c]
                var n = 1
                while c + n < r.count && r[c + n].cell == slot.cell { n += 1 }
                let merge = (n > 1 ? "<w:gridSpan w:val=\"\(n)\"/>" : "")
                    + (slot.rows == 1 ? "" : slot.top ? "<w:vMerge w:val=\"restart\"/>" : "<w:vMerge/>")
                out += cell(para(slot.top ? slot.text : "", cellStyle), col * n, merge)
                c += n
            }
            out += "</w:tr>"
        }
        return out + "</w:tbl>"
    }

    static func picture(_ rel: String, _ k: Int, _ size: (Int, Int), _ maxHeight: Double, _ alt: String) -> String {
        let cx = Double(size.0) * emuPerPixel
        let cy = Double(size.1) * emuPerPixel
        let shrink = min(1, min(Double(textWidthEmu) / cx, maxHeight * 914400 / cy))
        let w = Int(cx * shrink)
        let h = Int(cy * shrink)
        return "<w:p><w:pPr><w:pStyle w:val=\"Figure\"/></w:pPr><w:r><w:drawing>"
            + "<wp:inline distT=\"0\" distB=\"0\" distL=\"0\" distR=\"0\"><wp:extent cx=\"\(w)\" cy=\"\(h)\"/>"
            + "<wp:docPr id=\"\(k)\" name=\"Picture \(k)\" descr=\"\(x(alt))\"/>"
            + "<wp:cNvGraphicFramePr><a:graphicFrameLocks noChangeAspect=\"1\"/></wp:cNvGraphicFramePr>"
            + "<a:graphic><a:graphicData uri=\"http://schemas.openxmlformats.org/drawingml/2006/picture\"><pic:pic>"
            + "<pic:nvPicPr><pic:cNvPr id=\"\(k)\" name=\"Picture \(k)\"/><pic:cNvPicPr/></pic:nvPicPr>"
            + "<pic:blipFill><a:blip r:embed=\"\(rel)\"/><a:stretch><a:fillRect/></a:stretch></pic:blipFill>"
            + "<pic:spPr><a:xfrm><a:off x=\"0\" y=\"0\"/><a:ext cx=\"\(w)\" cy=\"\(h)\"/></a:xfrm>"
            + "<a:prstGeom prst=\"rect\"><a:avLst/></a:prstGeom></pic:spPr>"
            + "</pic:pic></a:graphicData></a:graphic></wp:inline></w:drawing></w:r></w:p>"
    }

    static func style(_ sid: String, _ name: String, _ ppr: String = "", _ rpr: String = "", based: String = "Normal",
                      extra: String = "", isDefault: Bool = false) -> String {
        let base = based.isEmpty ? "" : "<w:basedOn w:val=\"\(based)\"/>"
        return "<w:style w:type=\"paragraph\"\(isDefault ? " w:default=\"1\"" : "") w:styleId=\"\(sid)\"><w:name w:val=\"\(name)\"/>\(base)\(extra)<w:qFormat/>"
            + "<w:pPr>\(ppr)</w:pPr><w:rPr>\(rpr)</w:rPr></w:style>"
    }

    static func headingStyle(_ level: Int, _ size: Int) -> String {
        style("Heading\(level)", "heading \(level)",
              "<w:keepNext/><w:spacing w:before=\"360\" w:after=\"120\"/><w:outlineLvl w:val=\"\(level - 1)\"/>",
              "<w:b/><w:bCs/><w:sz w:val=\"\(size)\"/><w:szCs w:val=\"\(size)\"/>", extra: "<w:next w:val=\"Normal\"/>")
    }

    static let styles: String = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:styles \(wNs)>"
        + "<w:docDefaults><w:rPrDefault><w:rPr>"
        + "<w:rFonts w:ascii=\"\(font)\" w:hAnsi=\"\(font)\" w:cs=\"\(font)\" w:eastAsia=\"\(font)\"/>"
        + "<w:sz w:val=\"24\"/><w:szCs w:val=\"28\"/><w:lang w:val=\"en-US\" w:bidi=\"fa-IR\"/>"
        + "</w:rPr></w:rPrDefault><w:pPrDefault><w:pPr>"
        + "<w:bidi/><w:spacing w:after=\"120\" w:line=\"360\" w:lineRule=\"auto\"/><w:jc w:val=\"both\"/>"
        + "</w:pPr></w:pPrDefault></w:docDefaults>"
        + style("Normal", "Normal", based: "", isDefault: true)
        + style("Title", "Title", "<w:spacing w:after=\"480\"/><w:jc w:val=\"center\"/>", "<w:b/><w:bCs/><w:szCs w:val=\"48\"/>")
        + headingStyle(1, 40) + headingStyle(2, 34) + headingStyle(3, 30)
        + style("Verse", "Verse", "<w:spacing w:after=\"0\"/><w:jc w:val=\"center\"/>")
        + style("Note", "Footnote", "<w:pBdr><w:top w:val=\"single\" w:sz=\"4\" w:space=\"4\" w:color=\"999999\"/></w:pBdr>",
                "<w:sz w:val=\"20\"/><w:szCs w:val=\"22\"/>")
        + style("Code", "Code",
                "<w:shd w:val=\"clear\" w:color=\"auto\" w:fill=\"F4F4F4\"/><w:bidi w:val=\"0\"/>"
                    + "<w:spacing w:after=\"0\" w:line=\"240\" w:lineRule=\"auto\"/><w:jc w:val=\"left\"/>",
                "<w:rFonts w:ascii=\"Courier New\" w:hAnsi=\"Courier New\" w:cs=\"Courier New\"/><w:sz w:val=\"20\"/>")
        + style("TableText", "Table text", "<w:spacing w:after=\"0\"/><w:jc w:val=\"center\"/>")
        + style("Figure", "Figure", "<w:keepNext/><w:jc w:val=\"center\"/>")
        + style("Caption", "caption", "<w:jc w:val=\"center\"/>", "<w:i/><w:iCs/><w:sz w:val=\"20\"/><w:szCs w:val=\"22\"/>")
        + "</w:styles>"

    /// Width and height of a PNG, from its header.
    static func pngSize(_ data: Data) -> (Int, Int) {
        let b = [UInt8](data.prefix(24))
        func int(_ at: Int) -> Int { Int(b[at]) << 24 | Int(b[at + 1]) << 16 | Int(b[at + 2]) << 8 | Int(b[at + 3]) }
        return b.count >= 24 ? (int(16), int(20)) : (1, 1)
    }

    /// `image`: the PNG bytes of an asset by its src (assets/<file>), or nil when it is missing.
    public static func data(_ book: BookText, image: (String) -> Data?) -> Data {
        let levels = book.levels()
        var body: [String] = []
        if !book.title.isEmpty { body.append(para(book.title, "Title")) }
        var media: [(src: String, rel: String, png: Data)] = []  // in order of first use
        var verses: [[String]] = []
        func closeVerses() {
            if verses.isEmpty { return }
            body.append(table(verses, borders: false, cellStyle: "Verse"))
            body.append(para("", extra: "<w:spacing w:after=\"0\"/>"))  // Word needs a paragraph between tables
            verses.removeAll()
        }
        func rel(_ src: String) -> (String, Data)? {
            if let found = media.first(where: { $0.src == src }) { return (found.rel, found.png) }
            guard let png = image(src) else { return nil }
            media.append((src, "rIdImg\(media.count + 1)", png))
            return (media[media.count - 1].rel, png)
        }
        for b in book.blocks {
            if b.kind != .couplet { closeVerses() }
            switch b.kind {
            case .heading: body.append(para(b.text, "Heading\(levels[b.anchor] ?? 3)"))
            case .paragraph: body.append(para(b.text))
            case .couplet: verses.append(b.parts)
            case .note: body.append(para(b.text, "Note"))
            case .code: for line in b.text.components(separatedBy: "\n") { body.append(para(line, "Code", rtl: false)) }
            case .table where !b.rows.isEmpty:
                if !b.caption.isEmpty { body.append(para(b.caption, "Caption")) }
                body.append(table(b.rows, borders: true, cellStyle: "TableText", spans: b.spans))
                body.append(para("", extra: "<w:spacing w:after=\"0\"/>"))
            case .figure, .ornament:
                guard let (r, png) = rel(b.src) else { break }
                let maxHeight = b.kind == .figure ? 8.0 : 0.5
                body.append(picture(r, body.count + 1, pngSize(png), maxHeight, b.caption))
                if !b.caption.isEmpty { body.append(para(b.caption, "Caption")) }
            case .table: break
            }
        }
        closeVerses()
        let section = "<w:sectPr><w:pgSz w:w=\"11906\" w:h=\"16838\"/>"
            + "<w:pgMar w:top=\"1440\" w:right=\"1440\" w:bottom=\"1440\" w:left=\"1440\" w:header=\"708\" w:footer=\"708\" w:gutter=\"0\"/>"
            + "<w:bidi/></w:sectPr>"
        let document = "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?><w:document \(wNs)><w:body>"
            + body.joined() + section + "</w:body></w:document>"
        let rels = media.enumerated().map { k, m in
            "<Relationship Id=\"\(m.rel)\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/image\" Target=\"media/image\(k + 1).png\"/>"
        }.joined()
        let z = Zip()
        z.put("[Content_Types].xml",
              "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                  + "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
                  + "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
                  + "<Default Extension=\"xml\" ContentType=\"application/xml\"/><Default Extension=\"png\" ContentType=\"image/png\"/>"
                  + "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml\"/>"
                  + "<Override PartName=\"/word/styles.xml\" ContentType=\"application/vnd.openxmlformats-officedocument.wordprocessingml.styles+xml\"/>"
                  + "<Override PartName=\"/docProps/core.xml\" ContentType=\"application/vnd.openxmlformats-package.core-properties+xml\"/></Types>")
        z.put("_rels/.rels",
              "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                  + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                  + "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/officeDocument\" Target=\"word/document.xml\"/>"
                  + "<Relationship Id=\"rId2\" Type=\"http://schemas.openxmlformats.org/package/2006/relationships/metadata/core-properties\" Target=\"docProps/core.xml\"/></Relationships>")
        z.put("docProps/core.xml",
              "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                  + "<cp:coreProperties xmlns:cp=\"http://schemas.openxmlformats.org/package/2006/metadata/core-properties\" "
                  + "xmlns:dc=\"http://purl.org/dc/elements/1.1/\" xmlns:dcterms=\"http://purl.org/dc/terms/\" "
                  + "xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\">"
                  + "<dc:title>\(x(book.title))</dc:title><dc:language>fa-IR</dc:language><dc:creator>Ketab OCR</dc:creator>"
                  + "<dcterms:modified xsi:type=\"dcterms:W3CDTF\">\(Zip.utcNow())</dcterms:modified></cp:coreProperties>")
        z.put("word/_rels/document.xml.rels",
              "<?xml version=\"1.0\" encoding=\"UTF-8\" standalone=\"yes\"?>"
                  + "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
                  + "<Relationship Id=\"rIdStyles\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/styles\" Target=\"styles.xml\"/>\(rels)</Relationships>")
        z.put("word/document.xml", document)
        z.put("word/styles.xml", styles)
        for (k, m) in media.enumerated() { z.put("word/media/image\(k + 1).png", m.png, stored: true) }
        return z.finish()
    }
}
