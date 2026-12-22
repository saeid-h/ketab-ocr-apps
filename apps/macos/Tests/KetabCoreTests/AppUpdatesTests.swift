import Foundation
import Testing
@testable import KetabCore

@Suite struct AppUpdatesTests {
    private func updates(_ version: String, name: String = "app.dmg", schema: Int = 1) -> AppUpdates {
        var u = AppUpdates(platform: "macos", kind: "arm64", appVersion: "0.3.0")
        let json = """
        {"schema": \(schema), "release": "release-2027.01.01", "news": {"en": "New", "fa": "تازه"},
         "apps": {"macos": {"version": "\(version)",
          "files": {"arm64": {"name": "\(name)", "size": 6, "sha256": "00"}}}}}
        """
        u.get = { _ in Data(json.utf8) }
        return u
    }

    @Test func aNewerVersionIsOffered() throws {
        let u = try #require(try updates("0.10.0").check())
        #expect(u.version == "0.10.0")
        #expect(u.news["fa"] == "تازه")
        #expect(u.url.absoluteString == "https://github.com/saeid-h/ketab-ocr-apps/releases/download/release-2027.01.01/app.dmg")
    }

    @Test func theSameOrAnOlderVersionIsNot() throws {
        #expect(try updates("0.3.0").check() == nil)
        #expect(try updates("0.2.9").check() == nil)
    }

    @Test func offlineOrAnUnreadableListIsAnError() {
        var offline = updates("0.4.0")
        offline.get = { _ in throw URLError(.notConnectedToInternet) }
        #expect(throws: URLError.self) { try offline.check() }
        #expect(throws: ModelUpdateError.self) { try updates("0.4.0", schema: 2).check() }
        #expect(throws: ModelUpdateError.self) { try updates("0.4.0", name: "../../evil").check() }
    }
}

/// The Check step on a saved page: which lines it shows, and what a correction changes.
@Suite struct CheckTests {
    @Test func unsureLinesAreShownInOrderAndCorrectionsKept() throws {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent("check-\(UUID().uuidString)")
        defer { try? FileManager.default.removeItem(at: dir) }
        func line(_ text: String, _ visual: String, _ confidence: Double?, _ role: Role = .body) -> Line {
            Line(box: [0, 0, 100, 20], text: text, visual: visual, role: role, confidence: confidence)
        }
        let lines = [
            line("کتاب ۱۲", "۱۲ باتک", 0.99), line("گلستن", "نتسلگ", 0.5), line("سر صفحه", "هحفص رس", 0.4, .header),
            line("بوستان", "ناتسوب", 0.7), line("old", "old", nil),
        ]
        let pages = dir.appendingPathComponent("pages")
        try FileManager.default.createDirectory(at: pages, withIntermediateDirectories: true)
        try Page(name: "book_p0001", width: 100, height: 100, lines: lines, order: [2, 0, 3, 1, 4], pairs: [], assets: [])
            .json().write(to: pages.appendingPathComponent("book_p0001.json"))
        let job = BookJob(dir: dir)
        #expect(try job.unsure(0) == [3, 1])
        try job.check(0, line: 1, text: "گلستان ۱۲")
        #expect(try job.unsure(0) == [3])
        try job.check(0, line: 3, text: "بوستان")
        let page = try job.load(0)
        #expect(page.lines[1].text == "گلستان ۱۲")
        #expect(page.lines[1].visual == "۱۲ ناتسلگ")
        #expect(page.lines[3].visual == "ناتسوب")
        #expect(page.lines[1].confidence == 0.5)
        #expect(!page.lines.contains { $0.unsure })
    }
}
