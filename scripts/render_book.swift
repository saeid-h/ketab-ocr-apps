// Typeset the test book in samples/book/book.json (known text = exact ground truth).
//
//     swift scripts/render_book.swift        (macOS: CoreText shapes Persian, applies bidi and justifies)
//
// Writes samples/book/test_book.pdf: A5 pages rendered at 200 dpi (the resolution ketab-ocr renders PDFs at), each
// page one grayscale image, like a scanned book; and samples/book/ground_truth.json: every printed line of every
// page with its role, in reading order. The fonts (OFL) are downloaded into models/.cache/fonts/, not committed.

import CoreGraphics
import CoreText
import Foundation
import ImageIO

let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
let bookDir = root.appendingPathComponent("samples/book")
let fontDir = root.appendingPathComponent("models/.cache/fonts")
let fontURLs = [
    "vazirmatn": "https://github.com/rastikerdar/vazirmatn/raw/master/fonts/ttf/Vazirmatn-Regular.ttf",
    "vazirmatn-bold": "https://github.com/rastikerdar/vazirmatn/raw/master/fonts/ttf/Vazirmatn-Bold.ttf",
    // a classic Persian book face (like the Nazanin and Lotus faces most Persian books are set in)
    "parastoo": "https://github.com/rastikerdar/parastoo-font/raw/master/dist/Parastoo.ttf",
]

// A5 at 200 dpi
let dpi: CGFloat = 200
let pagePt = CGSize(width: 419.53, height: 595.28)
let W = Int((pagePt.width * dpi / 72).rounded()), H = Int((pagePt.height * dpi / 72).rounded())
let marginX: CGFloat = 130, marginTop: CGFloat = 150, marginBottom: CGFloat = 150
let textWidth = CGFloat(W) - 2 * marginX
let bodySize: CGFloat = 31, noteSize: CGFloat = 24, lineGap: CGFloat = 1.75
let ink = CGColor(gray: 0.08, alpha: 1)

func font(_ name: String, _ size: CGFloat) -> CTFont {
    let path = fontDir.appendingPathComponent("\(name).ttf")
    if !FileManager.default.fileExists(atPath: path.path) {
        try! FileManager.default.createDirectory(at: fontDir, withIntermediateDirectories: true)
        try! Data(contentsOf: URL(string: fontURLs[name]!)!).write(to: path)
    }
    let descriptors = CTFontManagerCreateFontDescriptorsFromURL(path as CFURL) as! [CTFontDescriptor]
    return CTFontCreateWithFontDescriptor(descriptors[0], size, nil)
}

let persianDigits = Array("۰۱۲۳۴۵۶۷۸۹")
func persian(_ n: Int) -> String { String(String(n).map { persianDigits[Int(String($0))!] }) }

struct Printed: Codable { let role: String; let text: String }

final class Page {
    let ctx = CGContext(data: nil, width: W, height: H, bitsPerComponent: 8, bytesPerRow: 0,
                        space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)!
    var y: CGFloat = marginTop  // from the top of the page
    var lines: [Printed] = []

    init() {
        ctx.setFillColor(gray: 1, alpha: 1)
        ctx.fill(CGRect(x: 0, y: 0, width: W, height: H))
    }

    func attributed(_ text: String, _ f: CTFont, align: CTTextAlignment = .right, indent: CGFloat = 0) -> NSAttributedString {
        var alignment = align, direction = CTWritingDirection.rightToLeft, first = indent
        var spacing = (lineGap - 1) * CTFontGetSize(f)
        let settings = [
            CTParagraphStyleSetting(spec: .alignment, valueSize: MemoryLayout<CTTextAlignment>.size, value: &alignment),
            CTParagraphStyleSetting(spec: .baseWritingDirection, valueSize: MemoryLayout<CTWritingDirection>.size, value: &direction),
            CTParagraphStyleSetting(spec: .firstLineHeadIndent, valueSize: MemoryLayout<CGFloat>.size, value: &first),
            CTParagraphStyleSetting(spec: .lineSpacingAdjustment, valueSize: MemoryLayout<CGFloat>.size, value: &spacing),
        ]
        let style = CTParagraphStyleCreate(settings, settings.count)
        // footnote markers: "[۱]" in the text is printed as a small raised digit
        let out = NSMutableAttributedString()
        var rest = Substring(text)
        func plain(_ s: Substring) {
            out.append(NSAttributedString(string: String(s), attributes: [
                NSAttributedString.Key(kCTFontAttributeName as String): f,
                NSAttributedString.Key(kCTForegroundColorAttributeName as String): ink,
            ]))
        }
        while let open = rest.firstIndex(of: "["), let close = rest[open...].firstIndex(of: "]") {
            plain(rest[..<open])
            out.append(NSAttributedString(string: String(rest[rest.index(after: open)..<close]), attributes: [
                NSAttributedString.Key(kCTFontAttributeName as String): CTFontCreateCopyWithAttributes(f, CTFontGetSize(f) * 0.6, nil, nil),
                NSAttributedString.Key(kCTForegroundColorAttributeName as String): ink,
                NSAttributedString.Key(kCTBaselineOffsetAttributeName as String): CTFontGetSize(f) * 0.45,
            ]))
            rest = rest[rest.index(after: close)...]
        }
        plain(rest)
        out.addAttribute(NSAttributedString.Key(kCTParagraphStyleAttributeName as String), value: style,
                         range: NSRange(location: 0, length: out.length))
        return out
    }

    /// Lays out a paragraph in [x, x + width] starting at y; records each printed line.
    func paragraph(_ text: String, _ f: CTFont, role: String, x: CGFloat = marginX, width: CGFloat = textWidth,
                   align: CTTextAlignment = .right, indent: CGFloat = 0, after: CGFloat = 0) {
        let string = attributed(text, f, align: align, indent: indent)
        let setter = CTFramesetterCreateWithAttributedString(string)
        let size = CTFramesetterSuggestFrameSizeWithConstraints(setter, CFRange(), nil,
                                                                CGSize(width: width, height: .greatestFiniteMagnitude), nil)
        let height = ceil(size.height)
        let top = CGFloat(H) - y
        let frame = CTFramesetterCreateFrame(setter, CFRange(), CGPath(rect: CGRect(x: x, y: top - height, width: width, height: height), transform: nil), nil)
        CTFrameDraw(frame, ctx)
        let plainText = string.string as NSString
        for line in CTFrameGetLines(frame) as! [CTLine] {
            let r = CTLineGetStringRange(line)
            let s = plainText.substring(with: NSRange(location: r.location, length: r.length))
            lines.append(Printed(role: role, text: s.trimmingCharacters(in: .whitespacesAndNewlines)))
        }
        y += height + after
        precondition(role == "pagenum" || y < CGFloat(H) - marginBottom, "page overflows: \(text.prefix(30))")
    }

    func rule(x0: CGFloat, x1: CGFloat, atY: CGFloat, width: CGFloat = 2) {
        ctx.setFillColor(ink)
        ctx.fill(CGRect(x: x0, y: CGFloat(H) - atY - width, width: x1 - x0, height: width))
    }
}

let book = try JSONSerialization.jsonObject(with: Data(contentsOf: bookDir.appendingPathComponent("book.json"))) as! [String: Any]
let header = book["header"] as! String
let body = font("parastoo", bodySize), note = font("parastoo", noteSize)
let headingFont = font("vazirmatn-bold", 44), subheadingFont = font("vazirmatn-bold", 34)
let titleFont = font("vazirmatn-bold", 96), smallFont = font("vazirmatn", 24)

var images: [CGImage] = []
var truth: [[String: Any]] = []
for (index, spec) in (book["pages"] as! [[String: Any]]).enumerated() {
    let page = Page()
    let number = index + 1
    if spec["header"] as? Bool ?? true {
        page.y = 70
        page.paragraph(header, smallFont, role: "header", align: .center)
        page.rule(x0: marginX, x1: CGFloat(W) - marginX, atY: page.y + 6, width: 1.5)
        page.y = marginTop
    } else {
        page.y = 380
    }
    for block in spec["blocks"] as! [[String: Any]] {
        switch block["type"] as! String {
        case "title": page.paragraph(block["text"] as! String, titleFont, role: "heading", align: .center, after: 30)
        case "subtitle": page.paragraph(block["text"] as! String, headingFont, role: "heading", align: .center, after: 20)
        case "centered": page.paragraph(block["text"] as! String, body, role: "body", align: .center, after: 6)
        case "space": page.y += CGFloat(block["height"] as! Int)
        case "heading": page.paragraph(block["text"] as! String, headingFont, role: "heading", align: .center, after: 34)
        case "subheading": page.paragraph(block["text"] as! String, subheadingFont, role: "heading", after: 14)
        case "paragraph":
            page.paragraph(block["text"] as! String, body, role: "body", align: .justified, indent: 40, after: 22)
        case "couplets":
            // each half in its own column, centred, right half first (it is read first); like printed verse, the whole
            // poem gets one size at which its longest half fits its column
            // (long verse may run into the side margins before it is set smaller)
            let gap: CGFloat = 50
            let pairs = block["pairs"] as! [[String]]
            let widest = pairs.flatMap { $0 }.map { text in
                CGFloat(CTLineGetTypographicBounds(CTLineCreateWithAttributedString(page.attributed(text, body)), nil, nil, nil))
            }.max()!
            let maxHalf = (CGFloat(W) - 160 - gap) / 2
            let size = min(bodySize, bodySize * (maxHalf - 12) / widest)
            let half = min(maxHalf, max((textWidth - gap) / 2, widest * size / bodySize + 12))
            let left = (CGFloat(W) - 2 * half - gap) / 2
            let verse = CTFontCreateCopyWithAttributes(body, size, nil, nil)
            page.y += 4
            for pair in pairs {
                let start = page.y
                page.paragraph(pair[0], verse, role: "poetry", x: left + half + gap, width: half, align: .center)
                let rightEnd = page.y
                page.y = start
                page.paragraph(pair[1], verse, role: "poetry", x: left, width: half, align: .center)
                precondition(page.y == rightEnd, "a half-line wrapped: \(pair)")
                page.y += 8
            }
            page.y += 18
        case "contents":
            for row in block["rows"] as! [[String]] {
                let start = page.y
                page.paragraph(row[0], body, role: "body", after: 0)
                let titleEnd = page.y
                page.y = start
                page.paragraph(row[1], body, role: "body", align: .left, after: 0)
                page.y = max(titleEnd, page.y) + 16
            }
        default: fatalError("unknown block \(block["type"]!)")
        }
    }
    let footnotes = spec["footnotes"] as? [String] ?? []
    if !footnotes.isEmpty {
        let height = CGFloat(footnotes.count) * noteSize * lineGap + 30
        precondition(page.y < CGFloat(H) - marginBottom - height, "footnotes overlap the text on page \(number)")
        page.y = CGFloat(H) - marginBottom - height
        page.rule(x0: CGFloat(W) - marginX - textWidth / 3, x1: CGFloat(W) - marginX, atY: page.y, width: 2)
        page.y += 18
        for f in footnotes { page.paragraph(f, note, role: "footnote", after: 0) }
    }
    if spec["number"] as? Bool ?? true {
        page.y = CGFloat(H) - 105
        page.paragraph(persian(number), smallFont, role: "pagenum", align: .center)
    }
    images.append(page.ctx.makeImage()!)
    truth.append(["page": number, "lines": page.lines.map { ["role": $0.role, "text": $0.text] }])
}

// an image-only PDF: each page is one full-page picture, as a scanner writes it
let pdfURL = bookDir.appendingPathComponent("test_book.pdf")
var box = CGRect(origin: .zero, size: pagePt)
let pdf = CGContext(pdfURL as CFURL, mediaBox: &box, [
    kCGPDFContextTitle as String: book["title"] as! String,
    kCGPDFContextCreator as String: "ketab-ocr-apps scripts/render_book.swift",
] as CFDictionary)!
for image in images {
    pdf.beginPDFPage(nil)
    pdf.interpolationQuality = .none
    pdf.draw(image, in: box)
    pdf.endPDFPage()
}
pdf.closePDF()

let json = try JSONSerialization.data(withJSONObject: ["source": "test_book.pdf", "pages": truth],
                                      options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
try (String(data: json, encoding: .utf8)! + "\n").write(to: bookDir.appendingPathComponent("ground_truth.json"),
                                                         atomically: true, encoding: .utf8)
print("wrote samples/book/test_book.pdf (\(images.count) pages, \(W)x\(H) px) and samples/book/ground_truth.json")
