import AppKit
import KetabCore
import SwiftUI

/// The Books tab: the book models, a new conversion, and the conversions so far.
struct BooksView: View {
    static let formatNames: [(BookFormat, String)] = [
        (.pdf, "book_format_pdf"), (.docx, "book_format_docx"), (.epub, "book_format_epub"),
        (.markdown, "book_format_markdown"), (.text, "book_format_text"),
    ]

    private var pack: ModelPack { .shared }
    private var conversions: Conversions { .shared }
    @ViewState private var setup: Setup?
    @ViewState private var chooseError = ""

    /// The chosen PDF, before it starts.
    struct Setup {
        let pdf: URL
        let count: Int
        var title: String
        var pages = ""
        var formats: Set<BookFormat> = [.pdf, .docx]
        var pagesError = false
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                Text(S.t("book_title")).font(.title2.bold())
                Text(S.t("book_intro")).fixedSize(horizontal: false, vertical: true)
                card { models }
                HStack {
                    Button(S.t("book_choose")) { choose() }
                        .buttonStyle(.borderedProminent)
                        .disabled(pack.state != .ready)
                    Text(pack.state != .ready ? S.t("book_need_models") : chooseError.isEmpty ? "" : S.t(chooseError))
                        .foregroundStyle(.secondary)
                }
                if setup != nil { setupView }
                Text(S.t("book_conversions")).font(.title3.bold()).padding(.top, 8)
                if conversions.all.isEmpty { Text(S.t("book_none")).foregroundStyle(.secondary) }
                ForEach(conversions.all) { c in card { row(c) } }
            }
            .padding(20)
            .frame(maxWidth: 760, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }

    private func card<V: View>(@ViewBuilder _ content: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 8, content: content)
            .padding(14)
            .frame(maxWidth: .infinity, alignment: .leading)
            .background(Color(red: 0.09, green: 0.47, blue: 0.49).opacity(0.08), in: RoundedRectangle(cornerRadius: 8))
    }

    @ViewBuilder private var models: some View {
        Text(S.t("book_models")).bold()
        switch pack.state {
        case .ready:
            Text(S.t("book_models_ready", S.mb(pack.size)))
            Button(S.t("book_models_delete")) {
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
            Text(S.t("book_models_notice", S.mb(pack.size))).font(.callout).foregroundStyle(.secondary)
                .fixedSize(horizontal: false, vertical: true)
            HStack {
                Button(S.t("book_models_download")) { pack.download() }.buttonStyle(.borderedProminent)
                Button(S.t("book_models_from_file")) {
                    let panel = NSOpenPanel()
                    panel.allowedContentTypes = [.zip]
                    if panel.runModal() == .OK, let url = panel.url { pack.installFile(url) }
                }
            }
        }
    }

    private func choose() {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [.pdf]
        guard panel.runModal() == .OK, let url = panel.url else { return }
        guard let pdf = try? PdfDocument(url: url) else {
            chooseError = "error_pdf"
            return
        }
        chooseError = ""
        setup = Setup(pdf: url, count: pdf.pageCount, title: url.deletingPathExtension().lastPathComponent)
    }

    @ViewBuilder private var setupView: some View {
        if let s = Binding($setup) {
            card {
                Text(s.wrappedValue.pdf.lastPathComponent).bold()
                Text(S.t("book_name"))
                TextField("", text: s.title).textFieldStyle(.roundedBorder)
                Text(S.t("book_pages"))
                TextField(S.t("book_all_pages", s.wrappedValue.count), text: s.pages).textFieldStyle(.roundedBorder)
                if s.wrappedValue.pagesError { Text(S.t("book_pages_bad", s.wrappedValue.count)).foregroundStyle(.red) }
                Text(S.t("book_formats"))
                HStack(spacing: 16) {
                    ForEach(Self.formatNames, id: \.0) { format, key in
                        Toggle(S.t(key), isOn: Binding(
                            get: { s.wrappedValue.formats.contains(format) },
                            set: { if $0 { s.wrappedValue.formats.insert(format) } else { s.wrappedValue.formats.remove(format) } }))
                    }
                }
                Text("\(S.t("book_output")): \(Self.folder(Self.name(s.wrappedValue)).path)").foregroundStyle(.secondary)
                    .font(.callout).textSelection(.enabled)
                HStack {
                    Button(S.t("book_start")) { start() }.buttonStyle(.borderedProminent)
                        .disabled(s.wrappedValue.formats.isEmpty)
                    Button(S.t("cancel")) { setup = nil }
                }
            }
        }
    }

    private static func name(_ s: Setup) -> String {
        let t = s.title.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? s.pdf.deletingPathExtension().lastPathComponent : t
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
        let name = Self.name(s)
        conversions.add(Conversion(id: f.string(from: Date()), pdf: s.pdf, title: name, pages: pages,
                                   formats: Self.formatNames.map(\.0).filter(s.formats.contains), output: Self.folder(name)))
        setup = nil
    }

    /// ~/Documents/Ketab OCR/<title>, numbered when that folder is taken.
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
        Text(c.title).bold()
        Text(status(c)).foregroundStyle(.secondary)
        if c.state != .done { ProgressView(value: Double(c.done), total: Double(max(1, total))) }
        HStack {
            if c.state == .running || c.state == .waiting { Button(S.t("book_stop")) { conversions.stop(c) } }
            if (c.state == .stopped || c.state == .failed) && pack.state == .ready {
                Button(S.t("book_resume")) { conversions.start(c) }.buttonStyle(.borderedProminent)
            }
            if c.state == .done {
                Button(S.t("book_open_folder")) { NSWorkspace.shared.open(c.output) }.buttonStyle(.borderedProminent)
            }
            if c.state != .running && c.state != .writing { Button(S.t("delete")) { conversions.delete(c) } }
        }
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
