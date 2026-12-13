// Shared by the macOS and iOS apps (the iOS project compiles this file from here).
import CryptoKit
import Foundation
import KetabCore
import Observation

/// The book model pack (docs/decisions/0006), as in the Android and Windows apps: downloaded once, on the user's
/// request, from the GitHub Release (the pack depends only on the model revision), or file by file from Hugging Face
/// at the pinned revision if that fails. Every model is checked against the sha256 in models/models.lock.json, built
/// into the app. Nothing is sent: the download is a plain GET.
@MainActor @Observable final class ModelPack {
    enum Status { case missing, downloading, ready, failed }

    /// Where the pack is: every combined release carries it. Release builds get their tag (`KetabReleaseTag` in
    /// Info.plist, from KETAB_RELEASE_TAG at build time); other builds use the latest release. The pack's name carries
    /// the model revision, so a release with another revision misses it and Hugging Face is used.
    static let releasePath: String = {
        let tag = Bundle.main.object(forInfoDictionaryKey: "KetabReleaseTag") as? String ?? ""
        return tag.isEmpty ? "latest/download" : "download/\(tag)"
    }()
    static let shared = ModelPack()

    private(set) var state = Status.missing
    private(set) var done: Int64 = 0
    private(set) var total: Int64 = 0
    private(set) var error = ""  // a string key

    let revision: String
    let upstreamTag: String
    let files: [String: (size: Int64, sha256: String)]
    private let url: URL
    private let mirror: String
    let root = Storage.data.appendingPathComponent("book-models")
    private var task: Task<Void, Never>?

    var size: Int64 { files.values.reduce(0) { $0 + $1.size } }

    private init() {
        let lock = (try? Data(contentsOf: Storage.lockFile)).flatMap { try? JSONSerialization.jsonObject(with: $0) as? [String: Any] } ?? [:]
        revision = lock["revision"] as? String ?? "unknown"
        upstreamTag = lock["upstream_tag"] as? String ?? ""
        var files: [String: (Int64, String)] = [:]
        for (name, value) in lock["files"] as? [String: [String: Any]] ?? [:] where value["pack"] as? String == "book" {
            files[name] = ((value["size"] as? NSNumber)?.int64Value ?? 0, value["sha256"] as? String ?? "")
        }
        self.files = files
        url = URL(string: "https://github.com/saeid-h/ketab-ocr-apps/releases/\(Self.releasePath)/ketab-book-models-\(revision.prefix(10)).zip")!
        mirror = "https://huggingface.co/\(lock["hf_repo"] as? String ?? "iw4p/ketab-ocr")/resolve/\(revision)/"
        state = installed() ? .ready : .missing
    }

    /// A model of the pack, e.g. "book/layout.onnx" (only there when `state` is ready).
    func file(_ name: String) -> URL { root.appendingPathComponent(name) }

    private var marker: URL { root.appendingPathComponent("verified") }

    private func fingerprint() -> String { files.keys.sorted().map { "\($0) \(files[$0]!.sha256)" }.joined(separator: "\n") }

    private func installed() -> Bool {
        guard (try? String(contentsOf: marker, encoding: .utf8)) == fingerprint() else { return false }
        return files.allSatisfy { name, f in
            ((try? FileManager.default.attributesOfItem(atPath: file(name).resolvingSymlinksInPath().path)[.size]) as? NSNumber)?.int64Value == f.size
        }
    }

    private func set(_ s: Status, _ done: Int64 = 0, _ total: Int64 = 0, error: String = "") {
        state = s
        self.done = done
        self.total = total
        self.error = error
    }

    func download() {
        let (url, mirror, files, size) = (url, mirror, files, size)
        install { dir, progress in
            let zip = dir.appendingPathExtension("zip")
            defer { try? FileManager.default.removeItem(at: zip) }
            do {
                try await Downloader.fetch(url, to: zip) { progress($0, $1 > 0 ? $1 : size) }
                try Self.unpack(zip, into: dir, files)
            } catch let e as URLError where e.code != .cancelled {
                // the release can't be reached: the same models one by one from Hugging Face
                try? FileManager.default.removeItem(at: dir)
                var start: Int64 = 0
                for (name, f) in files.sorted(by: { $0.key < $1.key }) {
                    let out = dir.appendingPathComponent(name)
                    try FileManager.default.createDirectory(at: out.deletingLastPathComponent(), withIntermediateDirectories: true)
                    let base = start
                    try await Downloader.fetch(URL(string: mirror + name)!, to: out) { n, _ in progress(base + n, size) }
                    try Self.check(out, name, f)
                    start += f.size
                }
            }
        }
    }

    /// The same pack from a file (downloaded with a browser, or copied from another Mac).
    func installFile(_ zip: URL) {
        let files = files
        install { dir, _ in try Self.unpack(zip, into: dir, files) }
    }

    private func install(_ fetch: @escaping @Sendable (URL, @escaping @Sendable (Int64, Int64) -> Void) async throws -> Void) {
        if state == .downloading || state == .ready { return }
        set(.downloading, 0, size)
        let (root, marker, fingerprint) = (root, marker, fingerprint())
        task = Task.detached { [self] in  // the pack lives as long as the app
            let tmp = root.appendingPathExtension("part")
            let fm = FileManager.default
            do {
                try? fm.removeItem(at: tmp)
                try fm.createDirectory(at: tmp, withIntermediateDirectories: true)
                try await fetch(tmp) { done, total in Task { @MainActor in self.progress(done, total) } }
                try Task.checkCancellation()
                try? fm.removeItem(at: root)
                try fm.moveItem(at: tmp, to: root)
                try fingerprint.write(to: marker, atomically: true, encoding: .utf8)
                // a model update in use may have changed some book models: those too
                let updates = ActiveModels.shared.updates
                try updates.fetchMissing(updates.active.bookFiles) { done, total in Task { @MainActor in self.progress(done, total) } }
                await set(.ready)
            } catch {
                try? fm.removeItem(at: tmp)
                let cancelled = error is CancellationError || (error as? URLError)?.code == .cancelled
                let key = error is BadPack ? "book_models_bad" : "book_models_network"
                await set(cancelled ? .missing : .failed, error: key)
            }
        }
    }

    private func progress(_ done: Int64, _ total: Int64) {
        if state == .downloading { set(.downloading, done, total) }
    }

    func cancel() { task?.cancel() }

    func delete() {
        task?.cancel()
        try? FileManager.default.removeItem(at: root)
        set(.missing)
    }

    struct BadPack: Error { let message: String }

    /// Unzips the pack's models into `dir` (only the files the lock names) and checks each one's size and sha256.
    nonisolated static func unpack(_ zip: URL, into dir: URL, _ files: [String: (size: Int64, sha256: String)]) throws {
        let entries: [Unzip.Entry]
        do { entries = try Unzip.entries(zip) } catch { throw BadPack(message: "the pack is not a zip file") }
        for entry in entries where files[entry.name] != nil {
            let out = dir.appendingPathComponent(entry.name)
            try FileManager.default.createDirectory(at: out.deletingLastPathComponent(), withIntermediateDirectories: true)
            do { try Unzip.extract(zip, entry, to: out) } catch { throw BadPack(message: "\(entry.name): \(error)") }
        }
        for (name, f) in files { try check(dir.appendingPathComponent(name), name, f) }
    }

    nonisolated static func check(_ url: URL, _ name: String, _ f: (size: Int64, sha256: String)) throws {
        guard let handle = try? FileHandle(forReadingFrom: url) else { throw BadPack(message: "\(name) is missing") }
        defer { try? handle.close() }
        var hash = SHA256()
        var size: Int64 = 0
        while let chunk = try handle.read(upToCount: 1 << 20), !chunk.isEmpty {
            hash.update(data: chunk)
            size += Int64(chunk.count)
        }
        let hex = hash.finalize().map { String(format: "%02x", $0) }.joined()
        if size != f.size || hex != f.sha256 { throw BadPack(message: "\(name) does not match") }
    }
}

/// One file downloaded to disk, with progress (bytes so far, bytes in all or 0); cancelled with its task.
final class Downloader: NSObject, URLSessionDownloadDelegate, @unchecked Sendable {
    private let destination: URL
    private let progress: @Sendable (Int64, Int64) -> Void
    private var continuation: CheckedContinuation<Void, Error>?
    private var moveError: Error?

    private init(_ destination: URL, _ progress: @escaping @Sendable (Int64, Int64) -> Void) {
        self.destination = destination
        self.progress = progress
    }

    static func fetch(_ url: URL, to destination: URL, progress: @escaping @Sendable (Int64, Int64) -> Void) async throws {
        let d = Downloader(destination, progress)
        let session = URLSession(configuration: .ephemeral, delegate: d, delegateQueue: nil)
        defer { session.finishTasksAndInvalidate() }
        let task = session.downloadTask(with: url)
        try await withTaskCancellationHandler {
            try await withCheckedThrowingContinuation { c in
                d.continuation = c
                task.resume()
            }
        } onCancel: {
            task.cancel()
        }
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didWriteData _: Int64, totalBytesWritten: Int64,
                    totalBytesExpectedToWrite: Int64) {
        progress(totalBytesWritten, max(0, totalBytesExpectedToWrite))
    }

    func urlSession(_ session: URLSession, downloadTask: URLSessionDownloadTask, didFinishDownloadingTo location: URL) {
        if let http = downloadTask.response as? HTTPURLResponse, !(200..<300).contains(http.statusCode) {
            moveError = URLError(.badServerResponse)
            return
        }
        do {
            try? FileManager.default.removeItem(at: destination)
            try FileManager.default.moveItem(at: location, to: destination)
        } catch {
            moveError = error
        }
    }

    func urlSession(_ session: URLSession, task: URLSessionTask, didCompleteWithError error: Error?) {
        if let error = error ?? moveError { continuation?.resume(throwing: error) } else { continuation?.resume() }
        continuation = nil
    }
}
