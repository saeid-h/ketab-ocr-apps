// Shared by the macOS and iOS apps (the iOS project compiles this file from here).
import Foundation
import KetabCore
import Observation

/// One book conversion: a PDF, the pages to convert (0-based), the formats and where they go. Its pages are analysed
/// into `dir` (`BookJob`), so a stopped conversion goes on where it stopped, even after the app was closed.
@MainActor @Observable final class Conversion: Identifiable {
    enum Status { case waiting, running, writing, stopped, failed, done }

    let id: String
    let pdf: URL
    let title: String
    let pages: [Int]
    let formats: [BookFormat]
    let output: URL
    var state = Status.stopped
    var done = 0
    var secondsPerPage = 0.0

    var dir: URL { Storage.books.appendingPathComponent(id) }

    init(id: String, pdf: URL, title: String, pages: [Int], formats: [BookFormat], output: URL) {
        self.id = id; self.pdf = pdf; self.title = title; self.pages = pages; self.formats = formats; self.output = output
    }

    func save() {
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let json: [String: Any] = [
            "pdf": Self.stored(pdf), "title": title, "output": Self.stored(output), "done": state == .done, "pages": pages,
            "formats": formats.map(\.rawValue),
        ]
        try? JSONSerialization.data(withJSONObject: json, options: [.prettyPrinted, .sortedKeys])
            .write(to: dir.appendingPathComponent("job.json"))
    }

    /// A path as job.json keeps it: under the home folder as "~/…", since an iOS app's home moves when it is updated.
    static func stored(_ url: URL) -> String {
        let home = NSHomeDirectory() + "/"
        return url.path.hasPrefix(home) ? "~/" + url.path.dropFirst(home.count) : url.path
    }

    static func restored(_ path: String) -> URL {
        URL(fileURLWithPath: path.hasPrefix("~/") ? NSHomeDirectory() + "/" + path.dropFirst(2) : path)
    }

    static func load(_ dir: URL) -> Conversion? {
        guard let d = try? Data(contentsOf: dir.appendingPathComponent("job.json")),
              let json = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let pdf = json["pdf"] as? String, let title = json["title"] as? String, let output = json["output"] as? String,
              let pages = json["pages"] as? [Int], let formats = json["formats"] as? [String] else { return nil }
        let c = Conversion(id: dir.lastPathComponent, pdf: restored(pdf), title: title, pages: pages,
                           formats: formats.compactMap(BookFormat.init(rawValue:)), output: restored(output))
        let job = BookJob(dir: c.dir)
        c.done = pages.filter(job.isDone).count
        c.state = json["done"] as? Bool == true ? .done : .stopped
        return c
    }
}

/// The book models, loaded once on the worker and kept while the pack is installed.
final class BookModelCache: @unchecked Sendable {
    static let shared = BookModelCache()
    private let lock = NSLock()
    private var models: BookModels?

    func get(pack: [String: URL]) throws -> BookModels {
        try lock.withLock {
            if let models { return models }
            func data(_ name: String) throws -> Data { try Data(contentsOf: pack[name]!) }
            let m = try BookModels(
                reader: ActiveModels.shared.reader(),
                layout: LayoutDetector(model: data("book/layout.onnx")),
                couplets: CoupletModel(model: data("book/couplets.onnx")),
                english: EnglishReader(model: data("book/english.onnx")),
                tables: TableModel(model: data("book/tables.onnx")))
            models = m
            return m
        }
    }

    func unload() { lock.withLock { models = nil } }
}

/// The conversions, run one at a time on a worker with the book models loaded once.
@MainActor @Observable final class Conversions {
    static let shared = Conversions()

    private(set) var all: [Conversion]
    private var running: Conversion?
    var isBusy: Bool { running != nil }
    private var task: Task<Void, Never>?

    private init() {
        let dirs = (try? FileManager.default.contentsOfDirectory(at: Storage.books, includingPropertiesForKeys: [.creationDateKey])) ?? []
        func created(_ u: URL) -> Date { (try? u.resourceValues(forKeys: [.creationDateKey]).creationDate) ?? .distantPast }
        all = dirs.sorted { created($0) > created($1) }.compactMap(Conversion.load)
    }

    func add(_ c: Conversion) {
        c.save()
        all.insert(c, at: 0)
        start(c)
    }

    func start(_ c: Conversion) {
        if c.state == .running || c.state == .writing { return }
        c.state = .waiting
        next()
    }

    func stop(_ c: Conversion) {
        if c === running { task?.cancel() } else if c.state == .waiting { c.state = .stopped }
    }

    func delete(_ c: Conversion) {
        stop(c)
        all.removeAll { $0 === c }
        let dir = c.dir
        Task {
            while running === c { try? await Task.sleep(for: .milliseconds(100)) }
            try? FileManager.default.removeItem(at: dir)
        }
    }

    /// Frees the book models when the pack is deleted.
    func unload() { if running == nil { BookModelCache.shared.unload() } }

    private func next() {
        guard running == nil, let c = all.last(where: { $0.state == .waiting }) else { return }  // the oldest first
        running = c
        c.state = .running
        let updates = ActiveModels.shared.updates  // the book models: a model update's where it changed them, else the pack's
        let pack = Dictionary(uniqueKeysWithValues: ModelPack.shared.files.keys.map { ($0, updates.url($0)) })
        let (dir, pdfURL, pages, title, formats, output) = (c.dir, c.pdf, c.pages, c.title, Set(c.formats), c.output)
        task = Task.detached { [self] in  // the queue lives as long as the app
            var result = Conversion.Status.done
            do {
                CrashLog.note("loading the book models")
                try updates.fetchMissing(updates.active.bookFiles) { _, _ in }  // if the pack came after a model update
                let models = try BookModelCache.shared.get(pack: pack)
                let job = BookJob(dir: dir)
                let pdf = try PdfDocument(url: pdfURL)
                let name = pdfURL.lastPathComponent
                for index in pages {
                    try Task.checkCancellation()
                    if job.isDone(index) { continue }
                    CrashLog.note("converting a book: page \(index + 1) of \(pdf.pageCount)")
                    let started = Date()
                    try autoreleasepool { _ = try job.analyze(models, pdf, index, pdfName: name) }
                    let seconds = Date().timeIntervalSince(started)
                    let done = pages.filter(job.isDone).count
                    await MainActor.run {
                        c.secondsPerPage = c.secondsPerPage == 0 ? seconds : 0.8 * c.secondsPerPage + 0.2 * seconds
                        c.done = done
                    }
                }
                try Task.checkCancellation()
                await MainActor.run { c.state = .writing }
                CrashLog.note("writing a converted book")
                try job.write(pages, title: title, formats: formats, pdf: pdf, output: output)
            } catch is CancellationError {
                result = .stopped
            } catch {
                NSLog("Ketab OCR: conversion failed: %@", String(describing: error))
                CrashLog.record("Book conversion failed", String(describing: error))
                result = .failed
            }
            CrashLog.note("idle")
            await finished(c, result)
        }
    }

    private func finished(_ c: Conversion, _ result: Conversion.Status) {
        c.state = result
        if result == .done { c.save() }
        running = nil
        next()
    }
}
