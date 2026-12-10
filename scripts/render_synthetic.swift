// Render the synthetic sample lines in samples/synthetic.json (known text = exact ground truth).
//
//     swift scripts/render_synthetic.swift        (macOS: CoreText shapes Persian and applies bidi)
//
// The fonts are open-licence (OFL) and downloaded into models/.cache/fonts/, not committed. Writes
// samples/lines/<name>.png (8-bit grayscale) and merges the texts into samples/ground_truth.json.
// The PNGs are committed, so other platforms never need to run this.

import CoreGraphics
import CoreText
import Foundation
import ImageIO
import UniformTypeIdentifiers

let root = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
let fontDir = root.appendingPathComponent("models/.cache/fonts")
let fontURLs = [
    "vazirmatn": "https://github.com/rastikerdar/vazirmatn/raw/master/fonts/ttf/Vazirmatn-Regular.ttf",
    "naskh": "https://github.com/google/fonts/raw/main/ofl/notonaskharabic/NotoNaskhArabic%5Bwght%5D.ttf",
]
let width = 900, lineHeight = 70, margin = 20, fontSize: CGFloat = 34

func font(_ name: String) throws -> CTFont {
    let path = fontDir.appendingPathComponent("\(name).ttf")
    if !FileManager.default.fileExists(atPath: path.path) {
        try FileManager.default.createDirectory(at: fontDir, withIntermediateDirectories: true)
        try Data(contentsOf: URL(string: fontURLs[name]!)!).write(to: path)
    }
    let descriptors = CTFontManagerCreateFontDescriptorsFromURL(path as CFURL) as! [CTFontDescriptor]
    return CTFontCreateWithFontDescriptor(descriptors[0], fontSize, nil)
}

func render(name: String, fontName: String, style: String, lines: [String]) throws {
    let height = 2 * margin + lineHeight * lines.count
    let ctx = CGContext(data: nil, width: width, height: height, bitsPerComponent: 8, bytesPerRow: 0,
                        space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue)!
    let paper: CGFloat, ink: CGFloat
    switch style {
    case "inverted": (paper, ink) = (0.13, 0.95)
    case "shaded": (paper, ink) = (1.0, 0.13)
    default: (paper, ink) = (1.0, 0.07)
    }
    ctx.setFillColor(gray: paper, alpha: 1)
    ctx.fill(CGRect(x: 0, y: 0, width: width, height: height))
    if style == "shaded" {  // uneven lighting: bright on the left, dark on the right
        let gradient = CGGradient(colorsSpace: CGColorSpaceCreateDeviceGray(),
                                  colors: [CGColor(gray: 0.99, alpha: 1), CGColor(gray: 0.70, alpha: 1)] as CFArray,
                                  locations: [0, 1])!
        ctx.drawLinearGradient(gradient, start: .zero, end: CGPoint(x: width, y: 0), options: [])
    }
    let ctFont = try font(fontName)
    for (i, text) in lines.enumerated() {
        let attributes: [NSAttributedString.Key: Any] = [
            NSAttributedString.Key(kCTFontAttributeName as String): ctFont,
            NSAttributedString.Key(kCTForegroundColorAttributeName as String): CGColor(gray: ink, alpha: 1),
        ]
        let line = CTLineCreateWithAttributedString(NSAttributedString(string: text, attributes: attributes))
        let lineWidth = CTLineGetTypographicBounds(line, nil, nil, nil)
        let baseline = height - (margin + i * lineHeight + 48)
        ctx.textPosition = CGPoint(x: CGFloat(width - 30) - CGFloat(lineWidth), y: CGFloat(baseline))  // right-aligned
        CTLineDraw(line, ctx)
    }
    let out = root.appendingPathComponent("samples/lines/\(name).png")
    let dest = CGImageDestinationCreateWithURL(out as CFURL, UTType.png.identifier as CFString, 1, nil)!
    CGImageDestinationAddImage(dest, ctx.makeImage()!, nil)
    guard CGImageDestinationFinalize(dest) else { fatalError("could not write \(out.path)") }
    print("wrote samples/lines/\(name).png")
}

let spec = try JSONSerialization.jsonObject(
    with: Data(contentsOf: root.appendingPathComponent("samples/synthetic.json"))) as! [String: [String: Any]]
let truthURL = root.appendingPathComponent("samples/ground_truth.json")
var truth = (try? JSONSerialization.jsonObject(with: Data(contentsOf: truthURL))) as? [String: String] ?? [:]
for (name, sample) in spec.sorted(by: { $0.key < $1.key }) {
    let lines = sample["lines"] as! [String]
    try render(name: name, fontName: sample["font"] as! String, style: sample["style"] as! String, lines: lines)
    truth["lines/\(name).png"] = lines.joined(separator: "\n")
}
let json = try JSONSerialization.data(withJSONObject: truth, options: [.prettyPrinted, .sortedKeys, .withoutEscapingSlashes])
try (String(data: json, encoding: .utf8)! + "\n").write(to: truthURL, atomically: true, encoding: .utf8)
