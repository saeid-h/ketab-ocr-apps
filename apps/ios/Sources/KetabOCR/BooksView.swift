import KetabCore
import SwiftUI
import UniformTypeIdentifiers

/// The Books tab: the book models, a new conversion, and the conversions so far (the macOS app's tab, with the
/// Files app in place of Finder).
struct BooksView: View {
    static let formatNames: [(BookFormat, String)] = [
        (.pdf, "book_format_pdf"), (.docx, "book_format_docx"), (.epub, "book_format_epub"),
        (.markdown, "book_format_markdown"), (.text, "book_format_text"),
    ]

    private var pack: ModelPack { .shared }
    private var conversions: Conversions { .shared }
    @State private var setup: Setup?
    @State private var chooseError = ""
    @State private var choosingPdf = false
    @State private var choosingPack = false

    /// The chosen PDF (a copy in the app's temporary folder), before it starts.
    struct Setup {
        let pdf: URL
        let name: String
        let count: Int
        var title: String
        var pages = ""
        var formats: Set<BookFormat> = [.pdf, .docx]
        var pagesError = false
    }

    var body: some View {
        NavigationStack {
            List {
                Section {
                    Text(S.t("book_intro")).font(.callout)
                }
                Section(S.t("book_models")) { models }
                Section {
                    Button(S.t("book_choose")) { choosingPdf = true }.disabled(pack.state != .ready)
                    if pack.state != .ready || !chooseError.isEmpty {
                        Text(pack.state != .ready ? S.t("book_need_models") : S.t(chooseError)).font(.footnote).foregroundStyle(.secondary)
                    }
                }
                if setup != nil { setupView }
                Section(S.t("book_conversions")) {
                    if conversions.all.isEmpty { Text(S.t("book_none")).foregroundStyle(.secondary) }
                    ForEach(conversions.all) { c in row(c) }
                }
                if conversions.isBusy {
                    Section { Text(S.t("book_keep_open")).font(.footnote).foregroundStyle(.secondary) }
                }
            }
            .navigationTitle(S.t("book_title"))
            .fileImporter(isPresented: $choosingPdf, allowedContentTypes: [.pdf]) { result in
                if case .success(let url) = result { choose(url) }
            }
            .fileImporter(isPresented: $choosingPack, allowedContentTypes: [.zip]) { result in
                // read in the background after this returns: keep access to the file until the app quits
                if case .success(let url) = result {
                    _ = url.startAccessingSecurityScopedResource()
                    pack.installFile(url)
                }
            }
        }
    }

    @ViewBuilder private var models: some View {
        switch pack.state {
        case .ready:
            Text(S.t("book_models_ready", S.mb(pack.size)))
            Button(S.t("book_models_delete"), role: .destructive) {
                conversions.unload()
                pack.delete()
            }
        case .downloading:
            ProgressView(value: Double(pack.done), total: Double(max(1, pack.total)))
            Text(S.t("book_models_progress", S.mb(pack.done), S.mb(pack.total))).monospacedDigit()
            Button(S.t("cancel")) { pack.cancel() }
        case .missing, .failed:
            if pack.state == .failed { Text(S.t(pack.error)).foregroundStyle(.red) }
            Text(S.t("book_models_missing", S.mb(pack.size)))
            Text(S.t("book_models_notice", S.mb(pack.size))).font(.footnote).foregroundStyle(.secondary)
            Button(S.t("book_models_download")) { pack.download() }
            Button(S.t("book_models_from_file")) { choosingPack = true }
        }
    }

    private func choose(_ url: URL) {
        guard let copy = try? Storage.copyIn(url), let pdf = try? PdfDocument(url: copy) else {
            chooseError = "error_pdf"
            return
        }
        chooseError = ""
        let name = url.deletingPathExtension().lastPathComponent
        setup = Setup(pdf: copy, name: name, count: pdf.pageCount, title: name)
    }

    @ViewBuilder private var setupView: some View {
        if let s = Binding($setup) {
            Section(s.wrappedValue.name) {
                LabeledContent(S.t("book_name")) { TextField("", text: s.title).multilineTextAlignment(.trailing) }
                LabeledContent(S.t("book_pages")) {
                    TextField(S.t("book_all_pages", s.wrappedValue.count), text: s.pages)
                        .multilineTextAlignment(.trailing).keyboardType(.numbersAndPunctuation)
                }
                if s.wrappedValue.pagesError { Text(S.t("book_pages_bad", s.wrappedValue.count)).foregroundStyle(.red) }
                ForEach(Self.formatNames, id: \.0) { format, key in
                    Toggle(S.t(key), isOn: Binding(
                        get: { s.wrappedValue.formats.contains(format) },
                        set: { if $0 { s.wrappedValue.formats.insert(format) } else { s.wrappedValue.formats.remove(format) } }))
                }
                Button(S.t("book_start")) { start() }.bold().disabled(s.wrappedValue.formats.isEmpty)
                Button(S.t("cancel"), role: .cancel) { setup = nil }
            }
        }
    }

    private static func name(_ s: Setup) -> String {
        let t = s.title.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? s.name : t
    }

    private func start() {
        guard var s = setup else { return }
        let spec = s.pages.trimmingCharacters(in: .whitespaces)
        let range = spec.isEmpty ? Array(1...max(1, s.count)) : PdfDocument.parseRange(spec)
        guard let range, range.allSatisfy({ $0 <= s.count }) else {
            s.pagesError = true
            setup = s
            return
        }
        var seen = Set<Int>()
        let pages = range.filter { seen.insert($0).inserted }.map { $0 - 1 }
        let f = DateFormatter()
        f.dateFormat = "yyyyMMdd-HHmmss-SSS"
        f.locale = Locale(identifier: "en_US_POSIX")
        let id = f.string(from: Date())
        // the PDF goes with the conversion's own folder, so it is there to resume and is deleted with it
        let dir = Storage.books.appendingPathComponent(id)
        let pdf = dir.appendingPathComponent("source.pdf")
        do {
            try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
            try FileManager.default.moveItem(at: s.pdf, to: pdf)
        } catch {
            chooseError = "error_pdf"
            setup = nil
            return
        }
        let name = Self.name(s)
        conversions.add(Conversion(id: id, pdf: pdf, title: name, pages: pages,
                                   formats: Self.formatNames.map(\.0).filter(s.formats.contains), output: Self.folder(name)))
        setup = nil
    }

    /// Documents/<title> (On My iPhone › Ketab OCR in Files), numbered when that folder is taken.
    @MainActor static func folder(_ title: String) -> URL {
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

    @ViewBuilder private func row(_ c: Conversion) -> some View {
        let total = c.pages.count
        VStack(alignment: .leading, spacing: 6) {
            Text(c.title).bold()
            Text(status(c)).font(.footnote).foregroundStyle(.secondary)
            if c.state != .done { ProgressView(value: Double(c.done), total: Double(max(1, total))) }
            if c.state == .done {
                Text(S.t("book_files_hint", c.output.lastPathComponent)).font(.footnote).foregroundStyle(.secondary)
            }
            HStack {
                if c.state == .running || c.state == .waiting { Button(S.t("book_stop")) { conversions.stop(c) } }
                if (c.state == .stopped || c.state == .failed) && pack.state == .ready {
                    Button(S.t("book_resume")) { conversions.start(c) }.buttonStyle(.borderedProminent)
                }
                if c.state == .done {
                    ShareLink(items: Self.files(c.output)) { Text(S.t("book_open_folder")) }.buttonStyle(.borderedProminent)
                }
                Spacer()
                if c.state != .running && c.state != .writing {
                    Button(S.t("delete"), role: .destructive) { conversions.delete(c) }
                }
            }
            .buttonStyle(.bordered)
        }
        .padding(.vertical, 4)
    }

    private static func files(_ folder: URL) -> [URL] {
        ((try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? [])
            .filter { !$0.lastPathComponent.hasPrefix(".") }.sorted { $0.lastPathComponent < $1.lastPathComponent }
    }

    private func status(_ c: Conversion) -> String {
        let total = c.pages.count
        switch c.state {
        case .running:
            let left = c.secondsPerPage > 0
                ? " · " + S.t("book_minutes_left", max(1, Int((Double(total - c.done) * c.secondsPerPage / 60).rounded(.up)))) : ""
            return S.t("book_running", min(total, c.done + 1), total) + left
        case .writing: return S.t("book_writing")
        case .waiting: return S.t("book_waiting")
        case .failed: return S.t("book_failed")
        case .done: return S.t("book_done", total)
        case .stopped: return S.t("book_stopped", c.done, total)
        }
    }
}
