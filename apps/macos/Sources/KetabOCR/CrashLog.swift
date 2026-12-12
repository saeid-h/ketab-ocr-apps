import Foundation

/// A plain-text crash report the user can copy from Help and send with an issue: crashes (with the stack of the thread
/// that crashed), failed readings and conversions, and a note on the next start when the app did not end normally (for
/// example when the system ended it for using too much memory), with what it was doing then. It holds no text or images
/// read; error messages in it can name a file the app was using. Shared by the macOS and iOS apps.
enum CrashLog {
    static var file: URL { Storage.data.appendingPathComponent("crash.log") }
    private static var marker: URL { Storage.data.appendingPathComponent("running.txt") }
    private static let maxBytes = 64 * 1024  // keep the newest part
    private static let lock = NSLock()

    /// The last run did not end normally (read once, at start).
    nonisolated(unsafe) private(set) static var lastRunCrashed = false

    /// At start: report the last run if it did not end normally, and catch crashes in this one.
    static func start() {
        try? FileManager.default.createDirectory(at: Storage.data, withIntermediateDirectories: true)
        if let data = try? Data(contentsOf: file), data.count > maxBytes { try? data.suffix(maxBytes).write(to: file) }
        if let last = try? String(contentsOf: marker, encoding: .utf8) {
            lastRunCrashed = true
            record("The app closed unexpectedly (a crash, or the system ended it, e.g. for memory)", "Last activity: \(last)")
        }
        installSignalHandlers()
        note("started")
    }

    /// What the app is doing now, kept until the next note: in the report if the app crashes meanwhile.
    static func note(_ activity: String) {
        try? (timestamp() + " " + activity).write(to: marker, atomically: true, encoding: .utf8)
    }

    /// On a normal exit.
    static func stop() { try? FileManager.default.removeItem(at: marker) }

    static func record(_ what: String, _ details: String) {
        lock.lock()
        defer { lock.unlock() }
        let entry = "=== \(timestamp()) \(what)\n\(environment)\n\(details)\n\n"
        if let handle = try? FileHandle(forWritingTo: file) {
            handle.seekToEndOfFile()
            handle.write(Data(entry.utf8))
            try? handle.close()
        } else {
            try? entry.write(to: file, atomically: true, encoding: .utf8)
        }
    }

    /// The report, or nil when there is none.
    static func read() -> String? {
        guard let text = try? String(contentsOf: file, encoding: .utf8), !text.isEmpty else { return nil }
        return text
    }

    static var environment: String {
        let info = ProcessInfo.processInfo
        #if os(iOS)
        let platform = "iOS"
        #else
        let platform = "macOS"
        #endif
        return "Ketab OCR \(Storage.appVersion) (\(platform)), \(platform) \(info.operatingSystemVersionString), "
            + "\(info.processorCount) CPUs, \(info.physicalMemory / 1_048_576) MB memory"
    }

    private static func timestamp() -> String {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "yyyy-MM-dd HH:mm:ss"
        return f.string(from: Date())
    }

    // A crash signal: write the text made at start and the stack, with async-signal-safe calls only, then crash as the
    // system would have (so the system's own crash report is still made).
    nonisolated(unsafe) private static var fd: Int32 = -1
    nonisolated(unsafe) private static var headers = [UnsafeMutablePointer<CChar>?](repeating: nil, count: 32)
    nonisolated(unsafe) private static var frames = UnsafeMutablePointer<UnsafeMutableRawPointer?>.allocate(capacity: 64)

    private static func installSignalHandlers() {
        fd = open(file.path, O_WRONLY | O_APPEND | O_CREAT, 0o644)
        let signals: [(Int32, String)] = [(SIGSEGV, "SIGSEGV"), (SIGBUS, "SIGBUS"), (SIGILL, "SIGILL"),
                                          (SIGABRT, "SIGABRT"), (SIGFPE, "SIGFPE"), (SIGTRAP, "SIGTRAP")]
        for (sig, name) in signals {
            headers[Int(sig)] = strdup("=== Crash (\(name)) in the run started \(timestamp())\n\(environment)\n")
            signal(sig) { sig in
                if CrashLog.fd >= 0, sig >= 0, sig < 32, let header = CrashLog.headers[Int(sig)] {
                    _ = write(CrashLog.fd, header, strlen(header))
                    backtrace_symbols_fd(CrashLog.frames, backtrace(CrashLog.frames, 64), CrashLog.fd)
                    _ = write(CrashLog.fd, "\n", 1)
                }
                signal(sig, SIG_DFL)
                raise(sig)
            }
        }
    }
}
