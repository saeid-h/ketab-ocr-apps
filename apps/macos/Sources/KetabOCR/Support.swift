import AppKit
import SwiftUI
import ImageIO
import KetabCore
import Observation

/// Where the app keeps its files, and its settings.
enum Storage {
    /// Set to keep everything in one folder (the screenshot tool does, to leave the user's own files alone).
    static let override = ProcessInfo.processInfo.environment["KETAB_OCR_DATA"]

    /// ~/Library/Application Support/KetabOCR: settings, book models, book conversions in progress.
    static let data: URL = override.map { URL(fileURLWithPath: $0) }
        ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("KetabOCR")

    static var books: URL { data.appendingPathComponent("books") }
    static var documents: URL { data.appendingPathComponent("documents") }

    /// Where converted books are written: ~/Documents/Ketab OCR.
    static var output: URL {
        override != nil ? data.appendingPathComponent("Documents/Ketab OCR")
            : FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Ketab OCR")
    }

    /// The repository, when the app runs from a build folder (`swift run`): models come from models/.cache there.
    static let repo = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()

    /// A bundled model, e.g. "models/v10.onnx": in the app's Resources/models, or the repository's model cache.
    static func bundled(_ name: String) -> URL {
        if let res = Bundle.main.resourceURL?.appendingPathComponent("models/\(name)"), FileManager.default.fileExists(atPath: res.path) {
            return res
        }
        return repo.appendingPathComponent("models/.cache/\(name)")
    }

    /// models.lock.json: the model revision and every model's size and sha256.
    static var lockFile: URL {
        if let res = Bundle.main.resourceURL?.appendingPathComponent("models.lock.json"), FileManager.default.fileExists(atPath: res.path) {
            return res
        }
        return repo.appendingPathComponent("models/models.lock.json")
    }

    private static var settingsFile: URL { data.appendingPathComponent("settings.json") }

    static func loadFarsi() -> Bool {
        guard let d = try? Data(contentsOf: settingsFile),
              let json = try? JSONSerialization.jsonObject(with: d) as? [String: Any] else { return false }
        return json["language"] as? String == "fa"
    }

    static func saveFarsi(_ fa: Bool) {
        try? FileManager.default.createDirectory(at: data, withIntermediateDirectories: true)
        try? JSONSerialization.data(withJSONObject: ["language": fa ? "fa" : "en"]).write(to: settingsFile)
    }

    /// The app's own list in the release's apps.json.
    static let platform = (name: "macos", kind: "arm64")

    static var appVersion: String { Bundle.main.infoDictionary?["CFBundleShortVersionString"] as? String ?? "dev" }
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

    static func cgImage(_ image: ColorImage) -> CGImage? {
        guard let provider = CGDataProvider(data: Data(image.rgb) as CFData) else { return nil }
        return CGImage(width: image.width, height: image.height, bitsPerComponent: 8, bitsPerPixel: 24, bytesPerRow: image.width * 3,
                       space: CGColorSpaceCreateDeviceRGB(), bitmapInfo: CGBitmapInfo(rawValue: CGImageAlphaInfo.none.rawValue),
                       provider: provider, decode: nil, shouldInterpolate: true, intent: .defaultIntent)
    }
}

extension S {
    // the shared table has the Mac's wording
    static let enPlatform: [String: String] = [:]
    static let faPlatform: [String: String] = [:]
}

/// SwiftUI's @State property wrapper. The macOS 27 SDK also declares a `State` macro whose plugin ships only with
/// Xcode, so the plain name does not build with the Command Line Tools alone.
typealias ViewState<Value> = SwiftUI.State<Value>
