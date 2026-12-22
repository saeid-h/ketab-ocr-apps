// Shared by the macOS and iOS apps (the iOS project compiles this file from here).
import CoreGraphics
import Foundation
import KetabCore
import Observation

/// One book: a PDF and the pages to read (0-based). Its pages are analysed into `dir` (`BookJob`), so a stopped reading
/// goes on where it stopped, even after the app was closed. Files are written from the saved pages, at any time later.
@MainActor @Observable final class Conversion: Identifiable, Checkable {
    enum Status { case waiting, running, stopped, failed, read }

    let id: String
    let pdf: URL
    let title: String
    let pages: [Int]
    let output: URL
    var state = Status.stopped
    var done = 0
    var secondsPerPage = 0.0
    var written: [BookFormat]  // the files made so far
    var writing = false
    var writeFailed = false
    /// Lines to check on each page read; pages not looked at yet are not in it.
    private(set) var toCheck: [Int: Int] = [:]
    @ObservationIgnored private var shown: (index: Int, page: Page)?
    @ObservationIgnored private var document: PdfDocument?

    var dir: URL { Storage.books.appendingPathComponent(id) }
    private var job: BookJob { BookJob(dir: dir) }

    init(id: String, pdf: URL, title: String, pages: [Int], output: URL, written: [BookFormat] = []) {
        self.id = id; self.pdf = pdf; self.title = title; self.pages = pages; self.output = output; self.written = written
    }

    /// `pdf` is copied into the book's own folder, so it is there to resume and is deleted with it.
    static func new(pdf: URL, title: String, pages: [Int]) throws -> Conversion {
        let id = Documents.newID()
        let dir = Storage.books.appendingPathComponent(id)
        try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let copy = dir.appendingPathComponent("source.pdf")
        try FileManager.default.copyItem(at: pdf, to: copy)
        return Conversion(id: id, pdf: copy, title: title, pages: pages, output: folder(title))
    }

    /// The output folder <title>, numbered when that folder is taken.
    static func folder(_ title: String) -> URL {
        var safe = String(title.map { "/:\\".contains($0) ? "_" : $0 }).trimmingCharacters(in: .whitespaces)
        if safe.isEmpty || safe.hasPrefix(".") { safe = "book" }
        let taken = Set(Conversions.shared.all.map(\.output.path))
        var folder = Storage.output.appendingPathComponent(safe)
        var n = 2
        while FileManager.default.fileExists(atPath: folder.path) || taken.contains(folder.path) {
            folder = Storage.output.appendingPathComponent("\(safe) (\(n))")
            n += 1
        }
        return folder
    }

    func save() {
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        let json: [String: Any] = [
            "pdf": Self.stored(pdf), "title": title, "output": Self.stored(output), "done": !written.isEmpty, "pages": pages,
            "formats": written.map(\.rawValue),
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

    /// A saved book, 0.2's too ("formats" were then the files asked for: made only when "done").
    static func load(_ dir: URL) -> Conversion? {
        guard let d = try? Data(contentsOf: dir.appendingPathComponent("job.json")),
              let json = try? JSONSerialization.jsonObject(with: d) as? [String: Any],
              let pdf = json["pdf"] as? String, let title = json["title"] as? String, let output = json["output"] as? String,
              let pages = json["pages"] as? [Int], let formats = json["formats"] as? [String] else { return nil }
        let written = json["done"] as? Bool == true ? formats.compactMap(BookFormat.init(rawValue:)) : []
        let c = Conversion(id: dir.lastPathComponent, pdf: restored(pdf), title: title, pages: pages, output: restored(output), written: written)
        c.done = pages.filter(c.job.isDone).count
        c.state = c.done == pages.count ? .read : .stopped
        return c
    }

    func isRead(_ index: Int) -> Bool { toCheck[index] != nil }

    /// Counts the lines to check of the pages read before (a long book takes a moment).
    func count() async {
        for index in pages where toCheck[index] == nil {
            let dir = dir
            let n = await Task.detached { () -> Int? in
                let job = BookJob(dir: dir)
                return job.isDone(index) ? (try? job.unsure(index).count) ?? 0 : nil
            }.value
            if let n, toCheck[index] == nil { toCheck[index] = n }
        }
    }

    func pageRead(_ index: Int, _ page: Page) { toCheck[index] = page.order.filter { page.lines[$0].unsure }.count }

    // MARK: Checkable

    var checkPages: [Int] { pages.filter(isRead) }
    func left(_ page: Int) -> Int { toCheck[page] ?? 0 }

    private func page(_ index: Int) -> Page? {
        if let shown, shown.index == index { return shown.page }
        guard let page = try? job.load(index) else { return nil }
        shown = (index, page)
        return page
    }

    func checkLines(_ index: Int) -> [(id: Int, line: LineBox)] {
        guard let page = page(index) else { return [] }
        return page.order.filter { !Role.outOfFlow.contains(page.lines[$0].role) }.map { id in
            let l = page.lines[id]
            return (id, LineBox(text: l.text, confidence: l.confidence ?? 1,
                                box: CGRect(x: l.box[0], y: l.box[1], width: l.box[2] - l.box[0], height: l.box[3] - l.box[1]), checked: l.checked == true))
        }
    }

    func pageImage(_ index: Int) async -> CGImage? {
        let (open, url) = (document, pdf)
        let result = await Task.detached { () -> (PdfDocument, CGImage)? in
            guard let doc = try? open ?? PdfDocument(url: url), let image = try? Images.cgImage(doc.render(index).0) else { return nil }
            return (doc, image)
        }.value
        if document == nil { document = result?.0 }
        return result?.1
    }

    func correct(_ index: Int, _ id: Int, _ text: String) {
        guard (try? job.check(index, line: id, text: text)) != nil else { return }
        shown = nil
        if let page = page(index) { pageRead(index, page) }
    }

    /// Makes the files from the saved pages, the user's corrections in them.
    func write(_ formats: Set<BookFormat>) {
        guard state == .read, !writing, !formats.isEmpty else { return }
        writing = true
        writeFailed = false
        CrashLog.note("writing a converted book")
        let (dir, pdf, pages, title, output) = (dir, pdf, pages, title, output)
        Task.detached {
            let result = Result { try BookJob(dir: dir).write(pages, title: title, formats: formats, pdf: PdfDocument(url: pdf), output: output) }
            await MainActor.run {
                self.writing = false
                switch result {
                case .success:
                    self.written = BookFormat.allCases.filter { formats.contains($0) || self.written.contains($0) }
                    self.save()
                case .failure(let error):
                    CrashLog.record("Writing a book failed", String(describing: error))
                    self.writeFailed = true
                }
            }
        }
    }

    /// The files there are, in the output folder.
    var files: [URL] { written.map { output.appendingPathComponent($0.file) }.filter { FileManager.default.fileExists(atPath: $0.path) } }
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

/// The books, read one at a time on a worker with the book models loaded once.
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
        let books = all
        Task { for c in books { await c.count() } }
    }

    func add(_ c: Conversion) {
        c.save()
        all.insert(c, at: 0)
        start(c)
    }

    func start(_ c: Conversion) {
        if c.state == .running || c.state == .read { return }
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
        let (dir, pdfURL, pages) = (c.dir, c.pdf, c.pages)
        task = Task.detached { [self] in  // the queue lives as long as the app
            var result = Conversion.Status.read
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
                    let page = try autoreleasepool { try job.analyze(models, pdf, index, pdfName: name) }
                    let seconds = Date().timeIntervalSince(started)
                    let done = pages.filter(job.isDone).count
                    await MainActor.run {
                        c.secondsPerPage = c.secondsPerPage == 0 ? seconds : 0.8 * c.secondsPerPage + 0.2 * seconds
                        c.done = done
                        c.pageRead(index, page)
                    }
                }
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
        running = nil
        next()
    }
}
