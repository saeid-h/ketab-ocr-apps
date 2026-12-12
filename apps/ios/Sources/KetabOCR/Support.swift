import ImageIO
import KetabCore
import UIKit

/// Where the app keeps its files, and its settings (the same names as the macOS app's, which the shared code uses).
enum Storage {
    /// Set to keep everything in one folder (the screenshot tool does, on the Simulator).
    static let override = ProcessInfo.processInfo.environment["KETAB_OCR_DATA"]

    /// Library/Application Support/KetabOCR: settings, book models, conversions in progress (not shown in Files).
    static let data: URL = override.map { URL(fileURLWithPath: $0) }
        ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("KetabOCR")

    static var books: URL { data.appendingPathComponent("books") }

    /// Finished books: the app's Documents folder, which the Files app shows as On My iPhone › Ketab OCR.
    static var output: URL {
        override != nil ? data.appendingPathComponent("Documents")
            : FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
    }

    /// A model inside the app, e.g. "models/v10.onnx".
    static func bundled(_ name: String) -> URL { Bundle.main.resourceURL!.appendingPathComponent("models/\(name)") }

    static var lockFile: URL { Bundle.main.resourceURL!.appendingPathComponent("models.lock.json") }

    private static var settingsFile: URL { data.appendingPathComponent("settings.json") }

    /// The saved language, or Farsi when the device's first language is Persian.
    static func loadFarsi() -> Bool {
        guard let d = try? Data(contentsOf: settingsFile),
              let json = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let language = json["language"] as? String else { return Locale.preferredLanguages.first?.hasPrefix("fa") == true }
        return language == "fa"
    }

    static func saveFarsi(_ fa: Bool) {
        try? FileManager.default.createDirectory(at: data, withIntermediateDirectories: true)
        try? JSONSerialization.data(withJSONObject: ["language": fa ? "fa" : "en"]).write(to: settingsFile)
    }

    static var appVersion: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "dev" }

    /// A copy of a file the user picked or shared, in the app's temporary folder (the original may go away).
    static func copyIn(_ url: URL) throws -> URL {
        let scoped = url.startAccessingSecurityScopedResource()
        defer { if scoped { url.stopAccessingSecurityScopedResource() } }
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("opened", isDirectory: true)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let copy = dir.appendingPathComponent("\(UUID().uuidString)-\(url.lastPathComponent)")
        try FileManager.default.copyItem(at: url, to: copy)
        return copy
    }
}

/// Images for display and reading.
enum Images {
    /// An image file: the picture to show and the gray image to read, both turned upright when the file says the
    /// camera was held sideways. Upright files are read from their own pixels, as the Python reference does.
    static func load(_ data: Data) -> (CGImage, Gray)? {
        guard let source = CGImageSourceCreateWithData(data as CFData, nil),
              let image = CGImageSourceCreateImageAtIndex(source, 0, nil) else { return nil }
        let props = CGImageSourceCopyPropertiesAtIndex(source, 0, nil) as? [CFString: Any]
        let orientation = props?[kCGImagePropertyOrientation] as? Int ?? 1
        if orientation != 1 {
            let options: [CFString: Any] = [
                kCGImageSourceCreateThumbnailFromImageAlways: true, kCGImageSourceCreateThumbnailWithTransform: true,
                kCGImageSourceThumbnailMaxPixelSize: max(image.width, image.height),
            ]
            if let upright = CGImageSourceCreateThumbnailAtIndex(source, 0, options as CFDictionary) {
                return (upright, Gray(cgImage: upright))
            }
        }
        guard let gray = try? Gray(data: data) else { return nil }
        return (image, gray)
    }

    /// A camera photo: drawn upright (UIImage keeps the orientation apart from the pixels).
    static func load(_ photo: UIImage) -> (CGImage, Gray)? {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let upright = UIGraphicsImageRenderer(size: photo.size, format: format).image { _ in photo.draw(at: .zero) }
        guard let image = upright.cgImage else { return nil }
        return (image, Gray(cgImage: image))
    }

    static func cgImage(_ image: ColorImage) -> CGImage? {
        guard let provider = CGDataProvider(data: Data(image.rgb) as CFData) else { return nil }
        return CGImage(width: image.width, height: image.height, bitsPerComponent: 8, bitsPerPixel: 24, bytesPerRow: image.width * 3,
                       space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.none.rawValue),
                       provider: provider, decode: nil, shouldInterpolate: true, intent: .defaultIntent)
    }
}
