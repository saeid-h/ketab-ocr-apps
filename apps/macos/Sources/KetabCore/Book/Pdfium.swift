// SPDX-License-Identifier: Apache-2.0
// Page rendering follows iw4p/ketab-ocr src/ketab_ocr/book/source.py (Apache-2.0, https://github.com/iw4p/ketab-ocr),
// which renders with pypdfium2; here PDFium is called directly (bblanchon/pdfium-binaries, Apache-2.0 / BSD).
// Modified: ported from Python to Swift (by way of the C# port in apps/windows). See NOTICE in the repository root.
import CPdfium
import Foundation

/// An 8-bit RGB image, row by row.
public struct ColorImage: Sendable {
    public let width: Int
    public let height: Int
    public var rgb: [UInt8]

    /// Pillow's convert("L").
    public var gray: Gray {
        var px = [UInt8](repeating: 0, count: width * height)
        for i in px.indices { px[i] = Gray.luma(rgb[3 * i], rgb[3 * i + 1], rgb[3 * i + 2]) }
        return Gray(width: width, height: height, pixels: px)
    }

    public func crop(x0: Int, y0: Int, x1: Int, y1: Int) -> ColorImage {
        var out = [UInt8](repeating: 0, count: (x1 - x0) * (y1 - y0) * 3)
        for y in y0..<y1 {
            let src = (y * width + x0) * 3
            let dst = (y - y0) * (x1 - x0) * 3
            out.replaceSubrange(dst..<(dst + (x1 - x0) * 3), with: rgb[src..<(src + (x1 - x0) * 3)])
        }
        return ColorImage(width: x1 - x0, height: y1 - y0, rgb: out)
    }
}

public enum PdfError: Error, LocalizedError {
    case password
    case unreadable(UInt)
    case page(Int)

    public var errorDescription: String? {
        switch self {
        case .password: return "The PDF has a password."
        case .unreadable(let code): return "This file is not a PDF PDFium can read (error \(code))."
        case .page(let n): return "Page \(n) can't be read."
        }
    }
}

/// A PDF opened with PDFium, the engine the reference renders with (through pypdfium2). PDFium is not thread safe:
/// every call goes through one lock.
public final class PdfDocument: @unchecked Sendable {
    public static let dpi = 200.0
    public static let maxSide = 2200.0

    nonisolated(unsafe) static var initialised = false
    static let lock = NSLock()

    private var doc: FPDF_DOCUMENT?
    public let pageCount: Int

    public init(url: URL) throws {
        Self.lock.lock()
        defer { Self.lock.unlock() }
        if !Self.initialised {
            FPDF_InitLibrary()
            Self.initialised = true
        }
        guard let d = FPDF_LoadDocument(url.path, nil) else {
            let error = FPDF_GetLastError()
            throw error == UInt(FPDF_ERR_PASSWORD) ? PdfError.password : PdfError.unreadable(error)
        }
        doc = d
        pageCount = Int(FPDF_GetPageCount(d))
    }

    deinit {
        Self.lock.lock()
        if let doc { FPDF_CloseDocument(doc) }
        Self.lock.unlock()
    }

    /// Pixels per PDF point for a page of this size (points): 200 dpi, the long side at most 2200 pixels.
    public static func scale(_ width: Double, _ height: Double) -> Double { min(dpi / 72, maxSide / max(width, height)) }

    /// The page as pypdfium2 renders it for ketab-ocr (`page.render(scale=scale)`): ceil(size x scale) pixels, filled
    /// white, the page stretched over it, annotations drawn. With the scale.
    public func render(_ index: Int) throws -> (ColorImage, Double) {
        Self.lock.lock()
        defer { Self.lock.unlock() }
        guard let page = FPDF_LoadPage(doc, Int32(index)) else { throw PdfError.page(index + 1) }
        defer { FPDF_ClosePage(page) }
        let w = Double(FPDF_GetPageWidthF(page)), h = Double(FPDF_GetPageHeightF(page))
        let scale = Self.scale(w, h)
        let bw = Int((w * scale).rounded(.up))
        let bh = Int((h * scale).rounded(.up))
        guard let bitmap = FPDFBitmap_CreateEx(Int32(bw), Int32(bh), Int32(FPDFBitmap_BGR), nil, 0) else {
            throw PdfError.page(index + 1)
        }
        defer { FPDFBitmap_Destroy(bitmap) }
        FPDFBitmap_FillRect(bitmap, 0, 0, Int32(bw), Int32(bh), 0xFFFF_FFFF)
        FPDF_RenderPageBitmap(bitmap, page, 0, 0, Int32(bw), Int32(bh), 0, FPDF_ANNOT)
        let stride = Int(FPDFBitmap_GetStride(bitmap))
        let buffer = FPDFBitmap_GetBuffer(bitmap)!.assumingMemoryBound(to: UInt8.self)
        var rgb = [UInt8](repeating: 0, count: bw * bh * 3)
        for y in 0..<bh {
            let row = buffer + y * stride
            for x in 0..<bw {
                let o = (y * bw + x) * 3
                rgb[o] = row[x * 3 + 2]
                rgb[o + 1] = row[x * 3 + 1]
                rgb[o + 2] = row[x * 3]
            }
        }
        return (ColorImage(width: bw, height: bh, rgb: rgb), scale)
    }

    /// "1-5,8,10-12" -> [1, 2, 3, 4, 5, 8, 10, 11, 12] (1-based); nil when the text is not a page range.
    public static func parseRange(_ spec: String) -> [Int]? {
        var out: [Int] = []
        for raw in spec.split(whereSeparator: { $0 == "," || $0 == "،" }) {
            let part = Geo.toAscii(String(raw).trimmed)
            if part.isEmpty { continue }
            let bounds = part.split(separator: "-", omittingEmptySubsequences: false).map { String($0).trimmed }
            guard bounds.count <= 2, let a = Int(bounds[0]) else { return nil }
            var b = a
            if bounds.count == 2 {
                guard let v = Int(bounds[1]) else { return nil }
                b = v
            }
            if a < 1 || b < a { return nil }
            out += Array(a...b)
        }
        return out.isEmpty ? nil : out
    }
}
