import CryptoKit
import Foundation

/// One model file: its size and sha256.
public struct ModelFile: Sendable, Equatable {
    public let size: Int64
    public let sha256: String
    public init(size: Int64, sha256: String) { self.size = size; self.sha256 = sha256 }
}

/// A set of model files from one Hub commit: the one the app came with, or one a model update installed.
public struct ModelSet: Sendable, Equatable {
    public static let lines = "book/lines.onnx"
    public let tag: String
    public let revision: String
    public let reader: String
    public let files: [String: ModelFile]

    public init(tag: String, revision: String, reader: String, files: [String: ModelFile]) {
        self.tag = tag; self.revision = revision; self.reader = reader; self.files = files
    }

    public var readerFile: String { "models/\(reader).onnx" }
    public var readerFiles: [String] { [readerFile, Self.lines] }
    public var bookFiles: [String] { files.keys.filter { $0.hasPrefix("book/") && $0 != Self.lines }.sorted() }

    static func files(_ json: Any?) throws -> [String: ModelFile] {
        guard let o = json as? [String: [String: Any]] else { throw ModelUpdateError.badList }
        return try o.mapValues { f in
            guard let size = (f["size"] as? NSNumber)?.int64Value, let sha = f["sha256"] as? String else { throw ModelUpdateError.badList }
            return ModelFile(size: size, sha256: sha)
        }
    }

    /// The set models/models.lock.json describes.
    public static func fromLock(_ data: Data) throws -> ModelSet {
        guard let lock = try JSONSerialization.jsonObject(with: data) as? [String: Any],
              let tag = lock["upstream_tag"] as? String, let revision = lock["revision"] as? String else { throw ModelUpdateError.badList }
        let files = try Self.files(lock["files"])
        guard let reader = files.keys.first(where: { $0.hasPrefix("models/") }) else { throw ModelUpdateError.badList }
        return ModelSet(tag: tag, revision: revision,
                        reader: String(reader.dropFirst("models/".count).dropLast(".onnx".count)), files: files)
    }

    var json: [String: Any] {
        ["tag": tag, "revision": revision, "reader": reader,
         "files": files.mapValues { ["size": $0.size, "sha256": $0.sha256] as [String: Any] }]
    }
}

/// The sample lines a new reader must read before the app switches to it.
public struct SelfTest: Sendable {
    public let maxCer: Double
    public let lines: [(image: URL, text: String)]
}

/// The answer to a check: a newer set to offer, or why there is none.
public enum ModelCheck: Sendable {
    /// A newer set; `download` are the files to fetch (`size` bytes).
    case offer(models: ModelSet, download: [String], size: Int64, selfTest: SelfTest)
    case current
    /// This app is too old for the newer model.
    case appTooOld
    /// No self-test lines kept yet (GitHub could not be reached the first time).
    case untestable
}

public enum ModelUpdateError: Error, LocalizedError {
    case badList
    case badFile(String)
    case selfTestFailed(Double)
    case noSelfTestYet
    case cancelled

    public var errorDescription: String? {
        switch self {
        case .badList: "the model list could not be read"
        case .badFile(let name): "\(name) does not match its sha256"
        case .selfTestFailed(let cer): String(format: "the new model misread the sample lines (%.1f%% of the letters)", 100 * cer)
        case .noSelfTestYet: "no self-test lines kept yet"
        case .cancelled: "cancelled"
        }
    }
}

/// Model updates (docs/models.md, ADR 0011), the same steps in every app: the model list from the latest release (the
/// Hub's newest tagged config.json when GitHub can't be reached), only the changed files downloaded by commit and
/// sha256-checked into a staging folder, the self-test lines read with the new reader, then one atomic replace
/// switches to it. The update folder holds only the files that differ from the ones the app came with; `url(_:)`
/// resolves every model to one or the other.
public final class ModelUpdates: @unchecked Sendable {
    public static let listSchema = 1
    public static let contracts: Set<Int> = [1]
    public static let listURL = "https://github.com/saeid-h/ketab-ocr-apps/releases/latest/download/"

    private let dir: URL
    public let builtIn: ModelSet
    private let builtInURL: (String) -> URL
    private let platform: String
    private let appVersion: String
    private let hubRepo: String
    private let lock = NSLock()
    private var cached: ModelSet?

    /// Fetches a URL (the list, the self-test images, the Hub's answers). Replaced in tests.
    public var get: (String) throws -> Data = ModelUpdates.defaultGet
    /// Downloads a URL into a file, reporting bytes done. Replaced in tests.
    public var download: (String, URL, (Int64) -> Void) throws -> Void = ModelUpdates.defaultDownload

    /// Why the app went back to its built-in models during this run, to show once ("" when it didn't).
    public private(set) var fellBack = ""

    /// - Parameters:
    ///   - dir: the app's folder for updates (holds active.json, updates/, selftest/)
    ///   - builtInURL: where a built-in model is (the reader inside the app, the book models in the pack)
    ///   - platform: this app's key in the list's min_app ("macos", "ios")
    public init(dir: URL, builtIn: ModelSet, builtInURL: @escaping (String) -> URL, platform: String, appVersion: String,
                hubRepo: String = "iw4p/ketab-ocr") {
        self.dir = dir; self.builtIn = builtIn; self.builtInURL = builtInURL
        self.platform = platform; self.appVersion = appVersion; self.hubRepo = hubRepo
    }

    private var fm: FileManager { .default }
    private var activeFile: URL { dir.appendingPathComponent("active.json") }
    private var updatesDir: URL { dir.appendingPathComponent("updates") }
    private var selfTestDir: URL { dir.appendingPathComponent("selftest") }
    private func folder(_ set: ModelSet) -> URL { updatesDir.appendingPathComponent(String(set.revision.prefix(10))) }

    /// The set the app reads with.
    public var active: ModelSet {
        lock.withLock {
            if let cached { return cached }
            let set = loadActive()
            cached = set
            return set
        }
    }

    public var updated: Bool { active != builtIn }

    private func differs(_ set: ModelSet, _ name: String) -> Bool { builtIn.files[name]?.sha256 != set.files[name]?.sha256 }

    /// Where a model of the active set is: the update folder for a file the update changed, else built in.
    public func url(_ name: String) -> URL { url(active, name) }

    private func url(_ set: ModelSet, _ name: String) -> URL {
        set != builtIn && set.files[name] != nil && differs(set, name) ? folder(set).appendingPathComponent(name) : builtInURL(name)
    }

    private func present(_ url: URL, _ file: ModelFile) -> Bool {
        ((try? fm.attributesOfItem(atPath: url.path)[.size]) as? NSNumber)?.int64Value == file.size
    }

    /// Files of the active set the update changed that are not downloaded yet (book models installed after the update).
    public func missing(_ names: [String]) -> [String] {
        let set = active
        guard set != builtIn else { return [] }
        return names.filter { n in set.files[n].map { differs(set, n) && !present(folder(set).appendingPathComponent(n), $0) } ?? false }
    }

    private func loadActive() -> ModelSet {
        guard let data = try? Data(contentsOf: activeFile),
              let d = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let tag = d["tag"] as? String, let revision = d["revision"] as? String, let reader = d["reader"] as? String,
              let files = try? ModelSet.files(d["files"]) else { return builtIn }
        let set = ModelSet(tag: tag, revision: revision, reader: reader, files: files)
        let complete = set.readerFiles.allSatisfy { n in
            guard let f = set.files[n] else { return false }
            return !differs(set, n) || present(folder(set).appendingPathComponent(n), f)
        }
        return complete ? set : builtIn
    }

    // MARK: checking

    /// A newer set to offer, or why there is none. Throws when neither list can be read.
    /// - Parameter bookInstalled: the book models are installed: their changes are part of the update too
    public func check(bookInstalled: Bool) throws -> ModelCheck {
        let entry: [String: Any]
        do {
            entry = try releaseList()
        } catch let first {
            do {
                entry = try hubList()
            } catch ModelUpdateError.noSelfTestYet {
                return .untestable
            } catch {
                throw first
            }
        }
        guard entry["schema"] as? Int == Self.listSchema, let contract = entry["contract"] as? Int, Self.contracts.contains(contract)
        else { return .appTooOld }
        let minimum = (entry["min_app"] as? [String: Any])?[platform] as? String ?? "0"
        if Self.compareVersions(appVersion, minimum) < 0 { return .appTooOld }
        guard let tag = entry["hub_tag"] as? String, let revision = entry["revision"] as? String, let reader = entry["reader"] as? String
        else { throw ModelUpdateError.badList }
        let files = try ModelSet.files(entry["files"])
        let set = ModelSet(tag: tag, revision: revision, reader: reader, files: files)
        let needed = set.readerFiles + (bookInstalled ? set.bookFiles : [])
        guard needed.allSatisfy({ files[$0] != nil }) else { return .appTooOld }
        let current = active
        if !needed.contains(where: { current.files[$0]?.sha256 != files[$0]!.sha256 }) { return .current }
        let download = needed.filter { differs(set, $0) && !sameAsActiveUpdate(set, $0) }
        guard let selftest = entry["selftest"] as? [String: Any], let maxCer = (selftest["max_cer"] as? NSNumber)?.doubleValue,
              let lines = selftest["lines"] as? [[String: Any]] else { throw ModelUpdateError.badList }
        let test = SelfTest(maxCer: maxCer, lines: lines.compactMap { l in
            guard let image = l["image"] as? String, let text = l["text"] as? String else { return nil }
            return (URL(fileURLWithPath: image), text)
        })
        return .offer(models: set, download: download, size: download.reduce(0) { $0 + files[$1]!.size }, selfTest: test)
    }

    private func sameAsActiveUpdate(_ set: ModelSet, _ name: String) -> Bool {
        let current = active
        return current != builtIn && current.files[name] != nil && current.files[name]?.sha256 == set.files[name]?.sha256 && differs(current, name)
    }

    private func json(_ data: Data) throws -> [String: Any] {
        guard let o = try JSONSerialization.jsonObject(with: data) as? [String: Any] else { throw ModelUpdateError.badList }
        return o
    }

    /// models.json of the latest release; its self-test images are kept (sha256-checked) for later checks.
    private func releaseList() throws -> [String: Any] {
        var entry = try json(get(Self.listURL + "models.json"))
        guard let selftest = entry["selftest"] as? [String: Any], let listed = selftest["lines"] as? [[String: Any]] else {
            throw ModelUpdateError.badList
        }
        try fm.createDirectory(at: selfTestDir, withIntermediateDirectories: true)
        var lines: [[String: Any]] = []
        for line in listed {
            guard let image = line["image"] as? String, let sha = line["sha256"] as? String, let text = line["text"] as? String
            else { throw ModelUpdateError.badList }
            let path = selfTestDir.appendingPathComponent((image as NSString).lastPathComponent)
            if (try? Data(contentsOf: path)).map(Self.sha256) != sha {
                let data = try get(Self.listURL + image)
                guard Self.sha256(data) == sha else { throw ModelUpdateError.badFile(image) }
                try data.write(to: path)
            }
            lines.append(["image": path.path, "text": text])
        }
        let kept: [String: Any] = ["max_cer": selftest["max_cer"] ?? 0, "lines": lines]
        try JSONSerialization.data(withJSONObject: kept).write(to: selfTestDir.appendingPathComponent("selftest.json"))
        entry["selftest"] = kept
        return entry
    }

    /// The newest tagged config.json on the Hub, when it lists the reader contract and every file's sha256
    /// (iw4p/ketab-ocr MODELS.md); the self-test lines kept from the last release list.
    private func hubList() throws -> [String: Any] {
        let api = "https://huggingface.co/api/models/\(hubRepo)"
        guard let tags = try json(get(api + "/refs"))["tags"] as? [[String: Any]] else { throw ModelUpdateError.badList }
        let versioned = tags.compactMap { t -> (name: String, commit: String)? in
            guard let name = t["name"] as? String, let commit = t["targetCommit"] as? String,
                  Self.parseVersion(String(name.trimmingPrefix("v"))).contains(where: { $0 > 0 }) else { return nil }
            return (name, commit)
        }
        guard let tag = versioned.max(by: { Self.compareVersions(String($0.name.trimmingPrefix("v")), String($1.name.trimmingPrefix("v"))) < 0 })
        else { throw ModelUpdateError.badList }
        let config = try json(get("https://huggingface.co/\(hubRepo)/resolve/\(tag.commit)/config.json"))
        guard let contract = config["contract"] as? Int, let hashes = config["files"] as? [String: String],
              let reader = config["default_version"] as? String else { throw ModelUpdateError.badList }
        guard let tree = try JSONSerialization.jsonObject(with: get("\(api)/tree/\(tag.commit)?recursive=true")) as? [[String: Any]]
        else { throw ModelUpdateError.badList }
        var sizes: [String: Int64] = [:]
        for t in tree where t["type"] as? String == "file" {
            if let path = t["path"] as? String, let size = (t["size"] as? NSNumber)?.int64Value { sizes[path] = size }
        }
        guard let kept = try? Data(contentsOf: selfTestDir.appendingPathComponent("selftest.json")) else { throw ModelUpdateError.noSelfTestYet }
        var files: [String: Any] = [:]
        for (name, sha) in hashes { if let size = sizes[name] { files[name] = ["size": size, "sha256": sha] } }
        return ["schema": Self.listSchema, "contract": contract, "hub_tag": tag.name, "revision": tag.commit, "reader": reader,
                "files": files, "min_app": [String: Any](), "selftest": try json(kept)]
    }

    // MARK: installing

    /// Downloads the offer into a staging folder (sha256-checked), reads the self-test lines with the new reader, then
    /// switches to it in one step and deletes the update it replaces. On any failure nothing changes.
    /// - Parameter progress: (bytes done, bytes in all) while downloading, then (-1, -1) while testing
    public func install(_ check: ModelCheck, progress: (Int64, Int64) -> Void, cancelled: () -> Bool = { false }) throws {
        guard case let .offer(set, download, size, selfTest) = check else { return }
        let staging = dir.appendingPathComponent("staging")
        try? fm.removeItem(at: staging)
        let old = updated ? folder(active) : nil
        do {
            try fm.createDirectory(at: staging, withIntermediateDirectories: true)
            for name in set.files.keys where differs(set, name) && !download.contains(name) && sameAsActiveUpdate(set, name) {
                let from = folder(active).appendingPathComponent(name)
                if present(from, set.files[name]!) {
                    let to = staging.appendingPathComponent(name)
                    try fm.createDirectory(at: to.deletingLastPathComponent(), withIntermediateDirectories: true)
                    try fm.copyItem(at: from, to: to)
                }
            }
            var done: Int64 = 0
            for name in download {
                if cancelled() { throw ModelUpdateError.cancelled }
                let start = done
                try fetch(set, name, to: staging.appendingPathComponent(name)) { progress(start + $0, size) }
                done += set.files[name]!.size
            }
            progress(-1, -1)
            func staged(_ name: String) throws -> Data {
                try Data(contentsOf: differs(set, name) ? staging.appendingPathComponent(name) : builtInURL(name))
            }
            let cer = try Self.selfTestCer(reader: staged(set.readerFile), lines: staged(ModelSet.lines), test: selfTest)
            if cer > selfTest.maxCer { throw ModelUpdateError.selfTestFailed(cer) }
            if cancelled() { throw ModelUpdateError.cancelled }
            let target = folder(set)
            try? fm.removeItem(at: target)
            try fm.createDirectory(at: updatesDir, withIntermediateDirectories: true)
            try fm.moveItem(at: staging, to: target)
        } catch {
            try? fm.removeItem(at: staging)
            throw error
        }
        // the switch: active.json written whole, then put in place in one step
        try JSONSerialization.data(withJSONObject: set.json, options: [.prettyPrinted, .sortedKeys]).write(to: activeFile, options: .atomic)
        if let old, old != folder(set) { try? fm.removeItem(at: old) }
        lock.withLock { cached = nil }
    }

    /// Downloads the files `missing(_:)` names into the active update's folder.
    public func fetchMissing(_ names: [String], progress: (Int64, Int64) -> Void) throws {
        let set = active
        let todo = missing(names)
        let total = todo.reduce(0) { $0 + set.files[$1]!.size }
        var done: Int64 = 0
        for name in todo {
            let start = done
            try fetch(set, name, to: folder(set).appendingPathComponent(name)) { progress(start + $0, total) }
            done += set.files[name]!.size
        }
    }

    private func fetch(_ set: ModelSet, _ name: String, to target: URL, progress: (Int64) -> Void) throws {
        try fm.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
        try download("https://huggingface.co/\(hubRepo)/resolve/\(set.revision)/\(name)", target, progress)
        guard try Self.sha256(file: target) == set.files[name]!.sha256 else {
            try? fm.removeItem(at: target)
            throw ModelUpdateError.badFile(name)
        }
    }

    /// The mean character error rate of a reader (with its line finder) on the self-test lines.
    public static func selfTestCer(reader: Data, lines: Data, test: SelfTest) throws -> Double {
        let ocr = try KetabOcr(reader: reader, lines: lines)
        var total = 0.0
        for line in test.lines { total += cer(try ocr.read(Gray(contentsOf: line.image)).text, line.text) }
        return total / Double(max(1, test.lines.count))
    }

    /// Edits needed to turn `text` into `truth`, per letter of `truth` (by Unicode scalar, as Python counts).
    public static func cer(_ text: String, _ truth: String) -> Double {
        let a = Array(text.unicodeScalars), b = Array(truth.unicodeScalars)
        var previous = Array(0...b.count)
        for i in 1...max(1, a.count) where !a.isEmpty {
            var row = [i] + Array(repeating: 0, count: b.count)
            for j in stride(from: 1, through: b.count, by: 1) {
                row[j] = min(previous[j] + 1, row[j - 1] + 1, previous[j - 1] + (a[i - 1] == b[j - 1] ? 0 : 1))
            }
            previous = row
        }
        return Double(previous[b.count]) / Double(max(1, b.count))
    }

    // MARK: the way back

    /// Back to the built-in models; the update is deleted. With a reason, it is shown once in Help.
    public func useBuiltIn(reason: String = "") {
        try? fm.removeItem(at: activeFile)
        try? fm.removeItem(at: updatesDir)
        if !reason.isEmpty { fellBack = reason }
        lock.withLock { cached = nil }
    }

    /// At start: an update in use when the app closed unexpectedly twice in a row is given up.
    public func checkCrashes(lastRunCrashed: Bool) {
        let counter = dir.appendingPathComponent("update-crashes.txt")
        guard fm.fileExists(atPath: activeFile.path), lastRunCrashed else {
            try? fm.removeItem(at: counter)
            return
        }
        let count = ((try? String(contentsOf: counter, encoding: .utf8)).flatMap { Int($0.trimmingCharacters(in: .whitespaces)) } ?? 0) + 1
        if count >= 2 {
            try? fm.removeItem(at: counter)
            useBuiltIn(reason: "the app closed unexpectedly twice in a row with the updated models")
        } else {
            try? fm.createDirectory(at: dir, withIntermediateDirectories: true)
            try? String(count).write(to: counter, atomically: true, encoding: .utf8)
        }
    }

    // MARK: helpers

    static func parseVersion(_ v: String) -> [Int] { v.split(separator: ".").map { Int($0.prefix(while: \.isNumber)) ?? 0 } }

    public static func compareVersions(_ a: String, _ b: String) -> Int {
        let x = parseVersion(a), y = parseVersion(b)
        for i in 0..<max(x.count, y.count) {
            let p = i < x.count ? x[i] : 0, q = i < y.count ? y[i] : 0
            if p != q { return p < q ? -1 : 1 }
        }
        return 0
    }

    public static func sha256(_ data: Data) -> String { SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined() }

    static func sha256(file: URL) throws -> String {
        let handle = try FileHandle(forReadingFrom: file)
        defer { try? handle.close() }
        var hasher = SHA256()
        while let chunk = try handle.read(upToCount: 1 << 16), !chunk.isEmpty { hasher.update(data: chunk) }
        return hasher.finalize().map { String(format: "%02x", $0) }.joined()
    }

    private static func defaultGet(_ url: String) throws -> Data {
        var request = URLRequest(url: URL(string: url)!)
        request.timeoutInterval = 30
        return try Self.wait { done in
            URLSession.shared.dataTask(with: request) { data, response, error in
                if let error { return done(.failure(error)) }
                guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode), let data else {
                    return done(.failure(URLError(.badServerResponse)))
                }
                done(.success(data))
            }.resume()
        }
    }

    private static func defaultDownload(_ url: String, _ target: URL, _ progress: (Int64) -> Void) throws {
        let temporary: URL = try Self.wait { done in
            URLSession.shared.downloadTask(with: URL(string: url)!) { file, response, error in
                if let error { return done(.failure(error)) }
                guard let http = response as? HTTPURLResponse, (200..<300).contains(http.statusCode), let file else {
                    return done(.failure(URLError(.badServerResponse)))
                }
                // the file is deleted when this returns: keep it
                let kept = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
                done(Result { try FileManager.default.moveItem(at: file, to: kept); return kept })
            }.resume()
        }
        try? FileManager.default.removeItem(at: target)
        try FileManager.default.moveItem(at: temporary, to: target)
        progress(((try? FileManager.default.attributesOfItem(atPath: target.path)[.size]) as? NSNumber)?.int64Value ?? 0)
    }

    private static func wait<T>(_ start: (@escaping @Sendable (Result<T, Error>) -> Void) -> Void) throws -> T {
        let semaphore = DispatchSemaphore(value: 0)
        nonisolated(unsafe) var result: Result<T, Error>?
        start { r in
            result = r
            semaphore.signal()
        }
        semaphore.wait()
        return try result!.get()
    }
}
