import AppKit
import SwiftUI
import ImageIO
import KetabCore
import Observation

/// The interface language; views that show text read it, so they are drawn again when it changes.
@MainActor @Observable final class Language {
    static let shared = Language()
    var fa: Bool = Storage.loadFarsi() {
        didSet { Storage.saveFarsi(fa) }
    }
}

/// The interface's text in the current language.
@MainActor enum S {
    static var fa: Bool { Language.shared.fa }

    /// Text for the key; {0}-style arguments, numbers in Persian digits in Farsi.
    static func t(_ key: String, _ args: Any...) -> String {
        var text = (fa ? faText[key] : nil) ?? enText[key] ?? key
        for (k, a) in args.enumerated() {
            let s: String
            switch a {
            case let d as Double: s = String(format: "%.1f", d)
            case let i as Int: s = String(i)
            default: s = "\(a)"
            }
            text = text.replacingOccurrences(of: "{\(k)}", with: fa && !(a is String) ? digits(s) : s)
        }
        return text
    }

    /// Western digits to Persian ones (and the decimal point to the Persian one).
    static func digits(_ s: String) -> String {
        String(String.UnicodeScalarView(s.unicodeScalars.map { c in
            if c.value >= 0x30 && c.value <= 0x39 { return Unicode.Scalar(0x06F0 + c.value - 0x30)! }
            return c == "." ? "\u{066B}" : c
        }))
    }

    static func mb(_ bytes: Int64) -> String { t("{0}", Int((Double(bytes) / 1e6).rounded())) }
}

/// Where the app keeps its files, and its settings.
enum Storage {
    /// Set to keep everything in one folder (the screenshot tool does, to leave the user's own files alone).
    static let override = ProcessInfo.processInfo.environment["KETAB_OCR_DATA"]

    /// ~/Library/Application Support/KetabOCR: settings, book models, book conversions in progress.
    static let data: URL = override.map { URL(fileURLWithPath: $0) }
        ?? FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask)[0].appendingPathComponent("KetabOCR")

    static var books: URL { data.appendingPathComponent("books") }

    /// Where converted books are written: ~/Documents/Ketab OCR.
    static var output: URL {
        override != nil ? data.appendingPathComponent("Documents/Ketab OCR")
            : FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0].appendingPathComponent("Ketab OCR")
    }

    /// The repository, when the app runs from a build folder (`swift run`): models come from models/.cache there.
    static let repo = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent()
        .deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()

    /// A bundled model, e.g. "models/v9.onnx": in the app's Resources/models, or the repository's model cache.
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

/// The shared reader (the line reader and the line finder), loaded on first use; one reading at a time.
final class Reader: @unchecked Sendable {
    static let shared = Reader()
    private let lock = NSLock()
    private var ocr: KetabOcr?

    var isLoaded: Bool { lock.withLock { ocr != nil } }

    func use<T>(_ body: (KetabOcr) throws -> T) throws -> T {
        lock.lock()
        defer { lock.unlock() }
        if ocr == nil {
            ocr = try KetabOcr(reader: Data(contentsOf: Storage.bundled("models/v9.onnx")),
                               lines: Data(contentsOf: Storage.bundled("book/lines.onnx")))
        }
        return try body(ocr!)
    }
}

/// SwiftUI's @State property wrapper. The macOS 27 SDK also declares a `State` macro whose plugin ships only with
/// Xcode, so the plain name does not build with the Command Line Tools alone.
typealias ViewState<Value> = SwiftUI.State<Value>
