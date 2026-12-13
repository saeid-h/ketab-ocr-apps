import Foundation
import Testing
@testable import KetabCore

/// Model updates (docs/models.md) against a fake release and Hub in a scratch folder, as in the other apps' tests: the
/// reader is the real one (models/.cache), so the self-test reads for real.
@Suite(.serialized) final class ModelUpdatesTests {
    static let new = String(repeating: "1", count: 40)
    static let selfTestLines = ["synth_digits.png", "synth_zwnj.png", "upstream_example_3.png"]

    let dir = FileManager.default.temporaryDirectory.appendingPathComponent("ketab-updates-\(UUID().uuidString)")
    let lockData = try! Data(contentsOf: repo.appendingPathComponent("models/models.lock.json"))
    var lock: [String: Any] { try! JSONSerialization.jsonObject(with: lockData) as! [String: Any] }
    var list: [String: Any] = [:]
    var github = true
    var hub: (refs: Any, config: Any, tree: Any)?
    var corrupt = false
    var downloads: [String] = []

    init() { list = makeList() }
    deinit { try? FileManager.default.removeItem(at: dir) }

    func sample(_ path: String) -> URL { repo.appendingPathComponent("samples/\(path)") }

    /// models.json as the release job builds it, for a newer Hub tag on another commit.
    func makeList(tag: String = "v9.9.9", revision: String = new) -> [String: Any] {
        let truth = try! JSONSerialization.jsonObject(with: Data(contentsOf: sample("ground_truth.json"))) as! [String: String]
        let lines = Self.selfTestLines.map { n -> [String: Any] in
            ["image": "selftest-\(n)", "sha256": ModelUpdates.sha256(try! Data(contentsOf: sample("lines/\(n)"))), "text": truth["lines/\(n)"]!]
        }
        return ["schema": 1, "contract": 1, "hf_repo": "iw4p/ketab-ocr", "hub_tag": tag, "revision": revision, "reader": "v10",
                "files": lock["files"]!, "min_app": ["macos": "0.2.0"], "selftest": ["max_cer": 0.05, "lines": lines]]
    }

    func setFile(_ name: String, sha: String) {
        var files = list["files"] as! [String: [String: Any]]
        files[name]!["sha256"] = sha
        list["files"] = files
    }

    /// The app's models as built from the lock, with the reader's (and optionally other files') sha256 made "older".
    func updates(older: [String] = []) -> ModelUpdates {
        let builtIn = try! ModelSet.fromLock(lockData)
        var files = builtIn.files
        for name in older + ["models/v10.onnx"] { files[name] = ModelFile(size: files[name]!.size, sha256: String(repeating: "0", count: 64)) }
        let u = ModelUpdates(dir: dir, builtIn: ModelSet(tag: builtIn.tag, revision: builtIn.revision, reader: builtIn.reader, files: files),
                             builtInURL: { cache.appendingPathComponent($0) }, platform: "macos", appVersion: "0.2.0")
        u.get = { [unowned self] url in
            if url.hasPrefix(ModelUpdates.listURL) {
                guard github else { throw URLError(.notConnectedToInternet) }
                let name = String(url.dropFirst(ModelUpdates.listURL.count))
                if name == "models.json" { return try JSONSerialization.data(withJSONObject: list) }
                return try Data(contentsOf: sample("lines/\(name.dropFirst("selftest-".count))"))
            }
            guard let hub else { throw URLError(.cannotConnectToHost) }
            return try JSONSerialization.data(withJSONObject: url.hasSuffix("/refs") ? hub.refs : url.hasSuffix("config.json") ? hub.config : hub.tree)
        }
        u.download = { [unowned self] url, target, progress in
            let after = url.components(separatedBy: "/resolve/")[1]
            let name = String(after.dropFirst(41))
            downloads.append("\(name)@\(after.prefix(40))")
            let source = cache.appendingPathComponent(name)
            if corrupt {
                try Data(count: Int((try FileManager.default.attributesOfItem(atPath: source.path)[.size] as! NSNumber).int64Value)).write(to: target)
            } else {
                try? FileManager.default.removeItem(at: target)
                try FileManager.default.copyItem(at: source, to: target)
            }
            progress(1)
        }
        return u
    }

    func offer(_ u: ModelUpdates, book: Bool = false) throws -> (check: ModelCheck, set: ModelSet, download: [String]) {
        let check = try u.check(bookInstalled: book)
        guard case let .offer(set, download, _, _) = check else { Issue.record("no offer: \(check)"); throw ModelUpdateError.badList }
        return (check, set, download)
    }

    func read(_ u: ModelUpdates) throws -> String {
        let ocr = try KetabOcr(reader: Data(contentsOf: u.url(u.active.readerFile)), lines: Data(contentsOf: u.url(ModelSet.lines)))
        return try ocr.read(Gray(contentsOf: sample("lines/upstream_example_1.png"))).text
    }

    @Test func anUpdateIsDownloadedTestedAndSwitchedTo() throws {
        let u = updates()
        let o = try offer(u)
        #expect(o.download == ["models/v10.onnx"])  // the line finder is the same as the built-in one
        try u.install(o.check, progress: { _, _ in })
        #expect(downloads == ["models/v10.onnx@\(Self.new)"])
        #expect(u.updated)
        #expect(u.active.tag == "v9.9.9" && u.active.revision == Self.new)
        #expect(u.url("models/v10.onnx") == dir.appendingPathComponent("updates/\(Self.new.prefix(10))/models/v10.onnx"))
        #expect(u.url(ModelSet.lines) == cache.appendingPathComponent(ModelSet.lines))
        #expect(!FileManager.default.fileExists(atPath: dir.appendingPathComponent("staging").path))
        #expect(try read(u) == "کتاب خواندن بهترین راه برای یادگیری است.")
        if case .current = try u.check(bookInstalled: false) {} else { Issue.record("not current") }
        #expect(updates().updated)  // a new start reads active.json
    }

    @Test func aFileWithTheWrongSha256ChangesNothing() throws {
        let u = updates()
        corrupt = true
        #expect(throws: ModelUpdateError.self) { try u.install(try self.offer(u).check, progress: { _, _ in }) }
        #expect(!u.updated)
        #expect(!FileManager.default.fileExists(atPath: dir.appendingPathComponent("staging").path))
    }

    @Test func aReaderThatFailsTheSelfTestChangesNothing() throws {
        var selftest = list["selftest"] as! [String: Any]
        selftest["lines"] = (selftest["lines"] as! [[String: Any]]).map { var l = $0; l["text"] = "متنی کاملاً دیگر که در تصویر نیست"; return l }
        list["selftest"] = selftest
        let u = updates()
        let o = try offer(u)
        do {
            try u.install(o.check, progress: { _, _ in })
            Issue.record("installed")
        } catch ModelUpdateError.selfTestFailed {}
        #expect(!u.updated)
    }

    @Test func aFailedSecondUpdateKeepsTheFirst() throws {
        let u = updates()
        try u.install(try offer(u).check, progress: { _, _ in })
        let first = u.active
        list = makeList(tag: "v9.9.10", revision: String(repeating: "2", count: 40))
        setFile("models/v10.onnx", sha: String(repeating: "f", count: 64))
        #expect(throws: ModelUpdateError.self) { try u.install(try self.offer(u).check, progress: { _, _ in }) }
        #expect(updates().active.revision == first.revision)
    }

    @Test func listsTheAppCannotUseAreNotOffered() throws {
        let u = updates()
        for change in [{ (l: inout [String: Any]) in l["contract"] = 2 }, { $0["min_app"] = ["macos": "9.0.0"] }, { $0["schema"] = 2 }] {
            list = makeList()
            change(&list)
            if case .appTooOld = try u.check(bookInstalled: false) {} else { Issue.record("offered") }
        }
    }

    @Test func theSameFilesAreCurrent() throws {
        setFile("models/v10.onnx", sha: String(repeating: "0", count: 64))
        if case .current = try updates().check(bookInstalled: false) {} else { Issue.record("not current") }
    }

    @Test func withoutGitHubTheHubListIsUsedWithTheKeptSelfTest() throws {
        let files = lock["files"] as! [String: [String: Any]]
        hub = (["tags": [["name": "v1.8.0", "targetCommit": lock["revision"]!], ["name": "v9.9.9", "targetCommit": Self.new]]],
               ["default_version": "v10", "contract": 1, "files": files.mapValues { $0["sha256"]! }],
               files.map { ["type": "file", "path": $0.key, "size": $0.value["size"]!] })
        let u = updates()
        github = false
        if case .untestable = try u.check(bookInstalled: false) {} else { Issue.record("not untestable") }  // no self-test lines yet
        github = true
        _ = try u.check(bookInstalled: false)  // keeps them
        github = false
        let o = try offer(u)
        #expect(o.set.tag == "v9.9.9")
        try u.install(o.check, progress: { _, _ in })
        #expect(u.active.revision == Self.new)
    }

    @Test func withoutGitHubAndAHubListWithoutFilesTheCheckFails() {
        hub = (["tags": [["name": "v1.8.0", "targetCommit": Self.new]]], ["default_version": "v10"], [Any]())
        github = false
        #expect(throws: URLError.self) { try self.updates().check(bookInstalled: false) }
    }

    @Test func bookModelsInstalledAfterAnUpdateGetItsChangedFiles() throws {
        let u = updates(older: ["book/english.onnx"])
        let o = try offer(u, book: false)
        #expect(!o.download.contains("book/english.onnx"))  // no book models yet: nothing of theirs to download
        try u.install(o.check, progress: { _, _ in })
        #expect(u.missing(u.active.bookFiles) == ["book/english.onnx"])
        try u.fetchMissing(u.active.bookFiles, progress: { _, _ in })
        #expect(u.missing(u.active.bookFiles).isEmpty)
        #expect(u.url("book/english.onnx").path.hasPrefix(dir.appendingPathComponent("updates").path))
        #expect(u.url("book/layout.onnx") == cache.appendingPathComponent("book/layout.onnx"))
    }

    @Test func twoUnexpectedExitsInARowGiveTheUpdateUp() throws {
        let u = updates()
        try u.install(try offer(u).check, progress: { _, _ in })
        u.checkCrashes(lastRunCrashed: true)
        #expect(u.updated)
        u.checkCrashes(lastRunCrashed: true)
        #expect(!u.updated)
        #expect(u.fellBack.contains("twice"))
    }

    @Test func aNormalExitResetsTheCount() throws {
        let u = updates()
        try u.install(try offer(u).check, progress: { _, _ in })
        u.checkCrashes(lastRunCrashed: true)
        u.checkCrashes(lastRunCrashed: false)
        u.checkCrashes(lastRunCrashed: true)
        #expect(u.updated)
    }

    @Test func backToTheBuiltInModels() throws {
        let u = updates()
        try u.install(try offer(u).check, progress: { _, _ in })
        u.useBuiltIn()
        #expect(!u.updated)
        #expect(!FileManager.default.fileExists(atPath: dir.appendingPathComponent("updates").path))
        #expect(u.fellBack == "")
    }

    @Test func cerCountsEdits() {
        #expect(ModelUpdates.cer("کتاب", "کتاب") == 0)
        #expect(ModelUpdates.cer("کتب", "کتاب") == 0.25)
        #expect(ModelUpdates.cer("", "کتاب") == 1)
    }
}
