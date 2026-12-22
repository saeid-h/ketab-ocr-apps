// Shared by the macOS and iOS apps, like every file here but App.swift and Support.swift (the iOS project compiles them
// from here). Each app has its own Storage, source buttons and wording.
import Foundation
import KetabCore
import Observation

/// The interface language and theme; views that show text read them, so they are drawn again when they change.
@MainActor @Observable final class Language {
    static let shared = Language()
    var fa: Bool = Storage.loadFarsi() {
        didSet { Storage.saveFarsi(fa) }
    }
    /// "system", "light" or "dark".
    var theme = UserDefaults.standard.string(forKey: "theme") ?? "system" {
        didSet { UserDefaults.standard.set(theme, forKey: "theme") }
    }
}

/// The interface's text in the current language.
@MainActor enum S {
    static var fa: Bool { Language.shared.fa }

    /// Text for the key; {0}-style arguments, numbers in Persian digits in Farsi.
    static func t(_ key: String, _ args: Any...) -> String {
        var text = (fa ? faPlatform[key] ?? faText[key] : nil) ?? enPlatform[key] ?? enText[key] ?? key
        for (k, a) in args.enumerated() {
            let s: String
            switch a {
            case let d as Double: s = String(format: "%.1f", d)
            case let i as Int: s = String(i)
            default: s = "\(a)"
            }
            text = text.replacingOccurrences(of: "{\(k)}", with: fa && !(a is String) ? digits(s) : s)
        }
        // a Farsi text that starts with a Latin word is still right to left
        guard fa, text.first?.isASCII == true, text.first?.isLetter == true,
              text.unicodeScalars.contains(where: { (0x0600...0x06FF).contains($0.value) }) else { return text }
        return "\u{200F}" + text
    }

    /// Western digits to Persian ones (and the decimal point to the Persian one).
    static func digits(_ s: String) -> String {
        String(String.UnicodeScalarView(s.unicodeScalars.map { c in
            if c.value >= 0x30 && c.value <= 0x39 { return Unicode.Scalar(0x06F0 + c.value - 0x30)! }
            return c == "." ? "\u{066B}" : c
        }))
    }

    static func mb(_ bytes: Int64) -> String { t("{0}", max(1, Int((Double(bytes) / 1e6).rounded()))) }

    static func unchecked(_ n: Int) -> String { n == 1 ? t("export_unchecked_one") : t("export_unchecked", n) }
    static func toCheck(_ n: Int) -> String { n == 1 ? t("to_check_one") : t("to_check", n) }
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
        if ocr == nil { ocr = try ActiveModels.shared.reader() }
        return try body(ocr!)
    }

    /// After a model update or going back: the next read loads the models again.
    func reset() { lock.withLock { ocr = nil } }
}
