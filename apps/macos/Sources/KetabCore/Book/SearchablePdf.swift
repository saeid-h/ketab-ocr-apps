// SPDX-License-Identifier: Apache-2.0
// The text layer follows iw4p/ketab-ocr src/ketab_ocr/book/searchable_pdf.py (Apache-2.0,
// https://github.com/iw4p/ketab-ocr): the same glyphless font, runs and placement. Modified: ported from Python to
// Swift (by way of the C# port in apps/windows) with a small PDF writer of our own in place of pikepdf (every page is
// its rendered image plus the text layer). See NOTICE in the repository root.
import Foundation

/// Searchable PDF: each page's image with an invisible text layer in reading order. What you copy or search is our
/// reading, drawn over the printed line: one run per line in visual (left-to-right) order, in a glyphless font (every
/// character has an empty glyph and a ToUnicode entry to itself) in render mode 3 (invisible), stretched to the line.
///
/// Pages are written as they come (`addPage`); `close` writes the page tree and the cross-reference table.
public final class SearchablePdf {
    static let fontKey = "FGL"

    /// fontTools' build of the glyphless TrueType font, as in searchable_pdf._glyphless_ttf.
    static let glyphlessTtf =
        "AAEAAAAKAIAAAwAgT1MvMkD2QTgAAAEoAAAAYGNtYXAADABGAAABkAAAACxnbHlmAAAAAAAAAcQAAAABaGVhZC2XOOIAAACsAAAANmhoZWEDIgEuAAAA5AAAACRobXR4AfQAAAAAAYgAAAAGbG9jYQAAAAAAAAG8AAAABm1heHAAAwACAAABCAAAACBuYW1lqWij/wAAAcgAAABmcG9zdABOAAAAAAIwAAAAJgABAAAAAQAAasZeHl8PPPUAAwPoAAAAAOdAfAEAAAAA50B8AQAAAAAAAAAAAAAAAwACAAAAAAAAAAEAAAMg/zgAAAH0AAAAAAAAAAEAAAAAAAAAAAAAAAAAAAABAAEAAAACAAAAAAAAAAAAAgAAAAAAAAAAAAAAAAAAAAAAAwH0AZAABQAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAPz8/PwAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAgAAAB9AAAAAAAAAAAAAIAAAADAAAAFAADAAEAAAAUAAQAGAAAAAIAAgAAAAD//wAA//8AAQAAAAAAAAAAAAAAAAAAAAAABAA2AAEAAAAAAAEACQAAAAEAAAAAAAIABwAJAAMAAQQJAAEAEgAQAAMAAQQJAAIADgAiR2x5cGhMZXNzUmVndWxhcgBHAGwAeQBwAGgATABlAHMAcwBSAGUAZwB1AGwAYQByAAAAAgAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACAAAASgAA"

    private let handle: FileHandle
    private var buffer = Data()
    private var count = 0
    private var offsets: [Int: Int] = [:]
    private var next = 9  // 1 catalog, 2 page tree, 3-8 the font
    private var kids: [Int] = []
    public var pages: Int { kids.count }

    static func f(_ v: Double) -> String { String(format: "%.2f", v) }

    /// Identity ToUnicode CMap: every 2-byte code maps to the same code point (bfrange blocks of at most 100).
    static func toUnicode() -> String {
        let ranges = [(0, 100), (100, 200), (200, 256)].map { r in
            "\(r.1 - r.0) beginbfrange\n"
                + (r.0..<r.1).map { String(format: "<%02X00> <%02XFF> <%02X00>", $0, $0, $0) }.joined(separator: "\n")
                + "\nendbfrange\n"
        }.joined()
        return "/CIDInit /ProcSet findresource begin\n12 dict begin\nbegincmap\n"
            + "/CIDSystemInfo << /Registry (Adobe) /Ordering (UCS) /Supplement 0 >> def\n"
            + "/CMapName /Adobe-Identity-UCS def\n/CMapType 2 def\n"
            + "1 begincodespacerange\n<0000> <FFFF>\nendcodespacerange\n" + ranges
            + "endcmap\nCMapName currentdict /CMap defineresource pop\nend\nend\n"
    }

    /// (box in PDF points from the top, visual text) for every line, reading order first.
    static func runs(_ page: Page, _ scale: Double) -> [([Double], String)] {
        let inOrder = Set(page.order)
        let order = page.order + page.lines.indices.filter { !inOrder.contains($0) }
        var heights = page.lines.map { Double($0.box[3] - $0.box[1]) }.sorted()
        if heights.isEmpty { heights = [10] }
        let band = 0.5 * heights[heights.count / 2]
        return order.map { page.lines[$0] }.filter { !$0.visual.isEmpty }.map { line in
            // a band of one height round the line's middle: every run gets the page's typical size
            let middle = Double(line.box[1] + line.box[3]) / 2
            let box = [Double(line.box[0]) / scale, (middle - band / 2) / scale, Double(line.box[2]) / scale, (middle + band / 2) / scale]
            // an ASCII hyphen at the right end makes pdfium join the line to the one before
            let text = line.visual.hasSuffix("-") ? String(line.visual.dropLast()) + "\u{2010}" : line.visual
            return (box, text)
        }
    }

    /// One invisible run filling the box (PDF points, y from the top) with the text.
    static func run(_ box: [Double], _ text: String, _ top: Double) -> String {
        let (x0, y0, x1, y1) = (box[0], box[1], box[2], box[3])
        let size = max(1, (y1 - y0) * 0.85)
        let stretch = 100 * max(1, x1 - x0) / (Double(text.len) * 0.5 * size)
        let baseline = top - y1 + 0.15 * (y1 - y0)
        let hex = text.utf16.map { String(format: "%04X", $0) }.joined()
        return "BT 3 Tr /\(fontKey) \(f(size)) Tf \(f(stretch)) Tz 1 0 0 1 \(f(x0)) \(f(baseline)) Tm <\(hex)> Tj ET\n"
    }

    public init(url: URL) throws {
        FileManager.default.createFile(atPath: url.path, contents: nil)
        handle = try FileHandle(forWritingTo: url)
        write(Data("%PDF-1.7\n%".utf8) + Data([0xE2, 0xE3, 0xCF, 0xD3, 0x0A]))
        obj(1, "<< /Type /Catalog /Pages 2 0 R >>")
        obj(3, "<< /Type /Font /Subtype /Type0 /BaseFont /GlyphLess /Encoding /Identity-H /DescendantFonts [4 0 R] /ToUnicode 7 0 R >>")
        obj(4, "<< /Type /Font /Subtype /CIDFontType2 /BaseFont /GlyphLess "
            + "/CIDSystemInfo << /Registry (Adobe) /Ordering (Identity) /Supplement 0 >> /FontDescriptor 5 0 R /DW 500 /CIDToGIDMap 6 0 R >>")
        obj(5, "<< /Type /FontDescriptor /FontName /GlyphLess /Flags 5 /FontBBox [0 -200 500 800] /ItalicAngle 0 /Ascent 800 "
            + "/Descent -200 /CapHeight 800 /StemV 80 /FontFile2 8 0 R >>")
        var map = [UInt8](repeating: 0, count: 2 * 65536)
        var i = 1
        while i < map.count { map[i] = 1; i += 2 }
        stream(6, Data(map), compress: true)
        stream(7, Data(Self.toUnicode().utf8), compress: true)
        let ttf = Data(base64Encoded: Self.glyphlessTtf)!
        stream(8, ttf, extra: "/Length1 \(ttf.count)")
    }

    private func write(_ data: Data) {
        buffer += data
        count += data.count
        if buffer.count > 1 << 20 { flush() }
    }

    private func write(_ text: String) { write(Data(text.utf8)) }

    private func flush() {
        handle.write(buffer)
        buffer.removeAll(keepingCapacity: true)
    }

    private func obj(_ n: Int, _ body: String) {
        offsets[n] = count
        write("\(n) 0 obj\n\(body)\nendobj\n")
    }

    private func stream(_ n: Int, _ data: Data, compress: Bool = false, extra: String = "") {
        let bytes = compress ? Deflate.zlib(data) : data
        offsets[n] = count
        let filter = compress ? " /Filter /FlateDecode" : ""
        write("\(n) 0 obj\n<< /Length \(bytes.count)\(filter)\(extra.isEmpty ? "" : " " + extra) >>\nstream\n")
        write(bytes)
        write("\nendstream\nendobj\n")
    }

    /// One page: its JPEG image (width x height pixels, RGB) at `scale` pixels per point, and the text.
    public func addPage(jpeg: Data, width: Int, height: Int, scale: Double, page: Page) {
        let w = Double(width) / scale
        let h = Double(height) / scale
        let image = next
        let content = next + 1
        let pageObj = next + 2
        next += 3
        offsets[image] = count
        write("\(image) 0 obj\n<< /Type /XObject /Subtype /Image /Width \(width) /Height \(height) "
            + "/ColorSpace /DeviceRGB /BitsPerComponent 8 /Filter /DCTDecode /Length \(jpeg.count) >>\nstream\n")
        write(jpeg)
        write("\nendstream\nendobj\n")
        var text = "q \(Self.f(w)) 0 0 \(Self.f(h)) 0 0 cm /Im0 Do Q\n"
        for (box, t) in Self.runs(page, scale) { text += Self.run(box, t, h) }
        stream(content, Data(text.utf8), compress: true)
        obj(pageObj, "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 \(Self.f(w)) \(Self.f(h))] "
            + "/Resources << /XObject << /Im0 \(image) 0 R >> /Font << /\(Self.fontKey) 3 0 R >> >> /Contents \(content) 0 R >>")
        kids.append(pageObj)
    }

    public func close() throws {
        obj(2, "<< /Type /Pages /Kids [\(kids.map { "\($0) 0 R" }.joined(separator: " "))] /Count \(kids.count) >>")
        let xref = count
        let size = next
        var table = "xref\n0 \(size)\n0000000000 65535 f \n"
        for n in 1..<size { table += String(format: "%010d 00000 n \n", offsets[n]!) }
        table += "trailer\n<< /Size \(size) /Root 1 0 R >>\nstartxref\n\(xref)\n%%EOF\n"
        write(table)
        flush()
        try handle.close()
    }
}
