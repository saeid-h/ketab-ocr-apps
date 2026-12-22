// Shared by the macOS and iOS apps: the images read (photos, screenshots, single PDF pages), kept so the user can come
// back to them.
import CoreGraphics
import Foundation
import ImageIO
import KetabCore
import Observation
import UniformTypeIdentifiers

/// One line read, and where it is on the page (image pixels).
struct LineBox: Sendable, Codable, Equatable {
    var text: String
    let confidence: Double
    let box: CGRect
    var checked = false

    /// The user should look at this line.
    var unsure: Bool { !checked && !text.isEmpty && confidence < Line.lowConfidence }
}

/// What the Check step works on: an image read, or a book (its pages by index).
@MainActor protocol Checkable: AnyObject, Observable {
    /// The pages read so far, in order.
    var checkPages: [Int] { get }
    /// How many lines of the page are left to check.
    func left(_ page: Int) -> Int
    /// The page's lines (reading order); the numbers are what `correct` takes.
    func checkLines(_ page: Int) -> [(id: Int, line: LineBox)]
    func pageImage(_ page: Int) async -> CGImage?
    func correct(_ page: Int, _ id: Int, _ text: String)
}

extension Checkable {
    var left: Int { checkPages.reduce(0) { $0 + left($1) } }
}

@MainActor @Observable final class Document: Identifiable, Checkable {
    let id: String
    let title: String
    let created: Date
    var lines: [LineBox] = []
    /// What is exported: the lines, and the user's own changes to them.
    var text = ""
    /// Copied, shared or saved: no longer among the unfinished.
    var exported = false

    var image: CGImage?
    @ObservationIgnored var gray: Gray?
    var selection: CGRect?  // image pixels
    var busy = false
    var status = ""  // a string key, or an error message
    var summary = ""

    var dir: URL { Storage.documents.appendingPathComponent(id) }

    init(id: String, title: String, created: Date) { self.id = id; self.title = title; self.created = created }

    private struct Saved: Codable {
        let title: String
        let created: Date
        let lines: [LineBox]
        let text: String
        let exported: Bool
    }

    func save() {
        let saved = Saved(title: title, created: created, lines: lines, text: text, exported: exported)
        try? JSONEncoder().encode(saved).write(to: dir.appendingPathComponent("document.json"), options: .atomic)
    }

    static func load(_ dir: URL) -> Document? {
        guard let data = try? Data(contentsOf: dir.appendingPathComponent("document.json")),
              let saved = try? JSONDecoder().decode(Saved.self, from: data) else { return nil }
        let d = Document(id: dir.lastPathComponent, title: saved.title, created: saved.created)
        d.lines = saved.lines
        d.text = saved.text
        d.exported = saved.exported
        return d
    }

    /// The image, from the store when the document is opened again.
    func loadImage() -> Bool {
        if image != nil { return true }
        guard let data = try? Data(contentsOf: dir.appendingPathComponent("image")), let (image, gray) = Images.load(data) else { return false }
        self.image = image
        self.gray = gray
        return true
    }

    // MARK: reading

    var canReadSelection: Bool { !busy && gray != nil && (selection.map { $0.width > 4 && $0.height > 4 } ?? false) }
    var canReadPage: Bool { !busy && gray != nil }

    /// Reads the selection or the whole page; `done` runs when lines were found.
    func read(selected: Bool, done: @escaping @MainActor () -> Void) {
        guard let gray, !busy else { return }
        let area = selected ? selection : nil
        if !selected { selection = nil }
        busy = true
        let loaded = Reader.shared.isLoaded
        status = loaded ? "reading" : "loading_model"
        CrashLog.note(loaded ? "reading an image" : "loading the reader model, then reading an image")
        let started = Date()
        Task.detached {
            let result: Result<[LineBox], Error> = Result {
                try Reader.shared.use { ocr in
                    guard let a = area?.integral.intersection(CGRect(x: 0, y: 0, width: gray.width, height: gray.height)), !a.isEmpty else {
                        return try ocr.readPage(gray).map { Self.box($0, 0, 0) }
                    }
                    let (x, y) = (Int(a.minX), Int(a.minY))
                    let crop = gray.crop(x0: x, y0: y, x1: Int(a.maxX), y1: Int(a.maxY))
                    return try ocr.readLines(crop).map { Self.box($0, x, y) }
                }
            }
            await MainActor.run {
                self.finish(result, Date().timeIntervalSince(started))
                if case .success(let found) = result, !found.isEmpty { done() }
            }
        }
    }

    nonisolated private static func box(_ l: ReadLine, _ dx: Int, _ dy: Int) -> LineBox {
        LineBox(text: l.recognition.text, confidence: Double(l.recognition.confidence),
                box: CGRect(x: l.left + dx, y: l.top + dy, width: l.right - l.left, height: l.bottom - l.top))
    }

    private func finish(_ result: Result<[LineBox], Error>, _ seconds: Double) {
        busy = false
        CrashLog.note("idle")
        switch result {
        case .success(let found):
            lines = found
            text = found.map(\.text).joined(separator: "\n")
            exported = false
            let mean = found.isEmpty ? 0 : found.reduce(0) { $0 + $1.confidence } / Double(found.count)
            summary = S.t("text_summary", found.count, Int((100 * mean).rounded()), seconds)
            status = found.isEmpty ? "nothing_found" : ""
            save()
        case .failure(let error):
            CrashLog.record("Reading failed", String(describing: error))
            status = error.localizedDescription
        }
    }

    // MARK: Checkable

    var checkPages: [Int] { lines.isEmpty ? [] : [0] }
    func left(_ page: Int) -> Int { lines.filter(\.unsure).count }
    func checkLines(_ page: Int) -> [(id: Int, line: LineBox)] { Array(lines.enumerated()).map { ($0.offset, $0.element) } }
    func pageImage(_ page: Int) async -> CGImage? { image }

    func correct(_ page: Int, _ id: Int, _ correction: String) {
        let old = lines[id].text
        lines[id].text = correction
        lines[id].checked = true
        // the text may hold the user's own changes: replace this line only
        var rows = text.components(separatedBy: "\n")
        if rows.count == lines.count {
            rows[id] = correction
            text = rows.joined(separator: "\n")
        } else if let r = text.range(of: old) {
            text.replaceSubrange(r, with: correction)
        }
        save()
    }
}

@MainActor @Observable final class Documents {
    static let shared = Documents()
    private(set) var all: [Document]  // newest first

    /// Off: the images read are deleted when the app closes (and, after a crash, when it starts).
    var keep: Bool {
        get { access(keyPath: \.keep); return UserDefaults.standard.object(forKey: "keep_documents") as? Bool ?? true }
        set { withMutation(keyPath: \.keep) { UserDefaults.standard.set(newValue, forKey: "keep_documents") } }
    }

    private init() {
        let dirs = (try? FileManager.default.contentsOfDirectory(at: Storage.documents, includingPropertiesForKeys: nil)) ?? []
        all = dirs.compactMap(Document.load).sorted { $0.created > $1.created }
        if !keep { all.forEach(delete) }
    }

    func forgetUnkept() { if !keep { all.forEach(delete) } }

    /// A new document from an image file's bytes; nil when it is no image.
    func add(_ data: Data, title: String) -> Document? {
        guard let (image, gray) = Images.load(data) else { return nil }
        let d = Document(id: Self.newID(), title: title, created: Date())
        d.image = image
        d.gray = gray
        do {
            try FileManager.default.createDirectory(at: d.dir, withIntermediateDirectories: true)
            try data.write(to: d.dir.appendingPathComponent("image"))
        } catch { return nil }
        d.save()
        all.insert(d, at: 0)
        return d
    }

    /// One PDF page as a document, from its lossless rendering.
    func add(_ page: CGImage, title: String) -> Document? {
        let data = NSMutableData()
        guard let out = CGImageDestinationCreateWithData(data, UTType.png.identifier as CFString, 1, nil) else { return nil }
        CGImageDestinationAddImage(out, page, nil)
        return CGImageDestinationFinalize(out) ? add(data as Data, title: title) : nil
    }

    func delete(_ d: Document) {
        all.removeAll { $0 === d }
        try? FileManager.default.removeItem(at: d.dir)
    }

    /// Folder names of documents and books: the time they were made.
    static func newID() -> String {
        let f = DateFormatter()
        f.dateFormat = "yyyyMMdd-HHmmss-SSS"
        f.locale = Locale(identifier: "en_US_POSIX")
        return f.string(from: Date())
    }
}
