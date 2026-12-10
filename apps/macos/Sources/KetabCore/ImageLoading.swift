import CoreGraphics
import Foundation
import ImageIO
import UniformTypeIdentifiers

extension Gray {
    /// An image file as Pillow's `Image.open(path).convert("L")` gives it: L = (19595 R + 38470 G + 7471 B + 0x8000)
    /// >> 16 on the stored values (no colour management), alpha ignored. The first frame of a multi-frame file.
    public init(contentsOf url: URL) throws {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, [kCGImageSourceShouldCache: false] as CFDictionary) else {
            throw CocoaError(.fileReadCorruptFile, userInfo: [NSFilePathErrorKey: url.path])
        }
        self.init(cgImage: image)
    }

    public init(data: Data) throws {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            throw CocoaError(.fileReadCorruptFile)
        }
        self.init(cgImage: image)
    }

    public init(cgImage image: CGImage) {
        let w = image.width
        let h = image.height
        if let gray = Gray.stored(image) {
            self = gray
            return
        }
        // other layouts (16-bit, palettes, CMYK, floats): drawn into 8-bit RGBA in the image's own colour space, so
        // the values are converted but not colour-managed
        let space = image.colorSpace?.model == .rgb ? image.colorSpace! : CGColorSpaceCreateDeviceRGB()
        var rgba = [UInt8](repeating: 0, count: w * h * 4)
        rgba.withUnsafeMutableBytes { buf in
            let ctx = CGContext(data: buf.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4,
                                space: space, bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
            ctx.interpolationQuality = .none
            ctx.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
        }
        var px = [UInt8](repeating: 0, count: w * h)
        for i in 0..<(w * h) { px[i] = Gray.luma(rgba[4 * i], rgba[4 * i + 1], rgba[4 * i + 2]) }
        self.init(width: w, height: h, pixels: px)
    }

    @inline(__always) static func luma(_ r: UInt8, _ g: UInt8, _ b: UInt8) -> UInt8 {
        UInt8((19595 * Int(r) + 38470 * Int(g) + 7471 * Int(b) + 0x8000) >> 16)
    }

    /// The decoded values themselves, for the 8-bit gray and RGB layouts image files decode to.
    static func stored(_ image: CGImage) -> Gray? {
        guard image.bitsPerComponent == 8, let model = image.colorSpace?.model, model == .rgb || model == .monochrome,
              let data = image.dataProvider?.data, let bytes = CFDataGetBytePtr(data) else { return nil }
        let w = image.width
        let h = image.height
        let bpp = image.bitsPerPixel / 8
        let stride = image.bytesPerRow
        let alpha = image.alphaInfo
        let info = image.bitmapInfo
        let little = info.contains(.byteOrder32Little) && bpp == 4
        if info.contains(.floatComponents) { return nil }
        var px = [UInt8](repeating: 0, count: w * h)
        if model == .monochrome {
            let first = alpha == .first || alpha == .premultipliedFirst || alpha == .noneSkipFirst
            let offset = bpp == 2 && first ? 1 : 0
            guard bpp == 1 || bpp == 2 else { return nil }
            if alpha == .premultipliedFirst || alpha == .premultipliedLast { return nil }
            for y in 0..<h { for x in 0..<w { px[y * w + x] = bytes[y * stride + x * bpp + offset] } }
            return Gray(width: w, height: h, pixels: px)
        }
        guard bpp == 3 || bpp == 4 else { return nil }
        if alpha == .premultipliedFirst || alpha == .premultipliedLast { return nil }  // stored values are not the file's
        let alphaFirst = alpha == .first || alpha == .noneSkipFirst
        // byte offsets of R, G, B in a pixel
        var (r, g, b) = bpp == 4 && alphaFirst ? (1, 2, 3) : (0, 1, 2)
        if little { (r, g, b) = alphaFirst ? (2, 1, 0) : (3, 2, 1) }
        for y in 0..<h {
            let row = bytes + y * stride
            for x in 0..<w {
                let p = row + x * bpp
                px[y * w + x] = luma(p[r], p[g], p[b])
            }
        }
        return Gray(width: w, height: h, pixels: px)
    }
}


/// PNG and JPEG files from pixels, with ImageIO.
enum ImageFile {
    static func encode(width: Int, height: Int, components: Int, pixels: [UInt8], type: UTType, quality: Double? = nil) -> Data {
        let space = components == 1 ? CGColorSpaceCreateDeviceGray() : CGColorSpaceCreateDeviceRGB()
        let provider = CGDataProvider(data: Data(pixels) as CFData)!
        let image = CGImage(width: width, height: height, bitsPerComponent: 8, bitsPerPixel: 8 * components,
                            bytesPerRow: width * components, space: space, bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.none.rawValue),
                            provider: provider, decode: nil, shouldInterpolate: false, intent: .defaultIntent)!
        let out = NSMutableData()
        let dest = CGImageDestinationCreateWithData(out as CFMutableData, type.identifier as CFString, 1, nil)!
        var options: [CFString: Any] = [:]
        if let quality { options[kCGImageDestinationLossyCompressionQuality] = quality }
        CGImageDestinationAddImage(dest, image, options as CFDictionary)
        CGImageDestinationFinalize(dest)
        return out as Data
    }
}

extension ColorImage {
    public func png() -> Data { ImageFile.encode(width: width, height: height, components: 3, pixels: rgb, type: .png) }
    public func jpeg(quality: Double = 0.8) -> Data {
        ImageFile.encode(width: width, height: height, components: 3, pixels: rgb, type: .jpeg, quality: quality)
    }

    /// An image file in colour (8-bit RGB), drawn without colour management, like the gray reader.
    public init(contentsOf url: URL) throws {
        guard let source = CGImageSourceCreateWithURL(url as CFURL, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else {
            throw CocoaError(.fileReadCorruptFile, userInfo: [NSFilePathErrorKey: url.path])
        }
        let w = image.width, h = image.height
        let space = image.colorSpace?.model == .rgb ? image.colorSpace! : CGColorSpaceCreateDeviceRGB()
        var rgba = [UInt8](repeating: 0, count: w * h * 4)
        rgba.withUnsafeMutableBytes { buf in
            let ctx = CGContext(data: buf.baseAddress, width: w, height: h, bitsPerComponent: 8, bytesPerRow: w * 4, space: space,
                                bitmapInfo: CGImageAlphaInfo.noneSkipLast.rawValue)!
            ctx.draw(image, in: CGRect(x: 0, y: 0, width: w, height: h))
        }
        var rgb = [UInt8](repeating: 0, count: w * h * 3)
        for i in 0..<(w * h) { rgb[3 * i] = rgba[4 * i]; rgb[3 * i + 1] = rgba[4 * i + 1]; rgb[3 * i + 2] = rgba[4 * i + 2] }
        self.init(width: w, height: h, rgb: rgb)
    }
}

extension Gray {
    public func png() -> Data { ImageFile.encode(width: width, height: height, components: 1, pixels: pixels, type: .png) }
}
