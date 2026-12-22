// Shared by the macOS and iOS apps: what is open, and the frame around it (title, the four steps, settings).
import KetabCore
import Observation
import SwiftUI

/// A PDF just opened, before the user says what to read of it.
@MainActor @Observable final class PdfChoice {
    enum Scope { case whole, some, one }

    let url: URL
    let pdf: PdfDocument
    var title: String
    var scope = Scope.whole
    var pages = ""
    var pagesWrong = false
    var page = 1 {
        didSet { if page != oldValue { show() } }
    }
    var image: CGImage?

    init(url: URL, pdf: PdfDocument) {
        self.url = url
        self.pdf = pdf
        title = url.deletingPathExtension().lastPathComponent
        show()
    }

    private func show() {
        let (pdf, page) = (pdf, page)
        Task.detached {
            let image = try? Images.cgImage(pdf.render(page - 1).0)
            await MainActor.run { if page == self.page { self.image = image } }
        }
    }

    var name: String {
        let t = title.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.isEmpty ? url.deletingPathExtension().lastPathComponent : t
    }

    /// The pages to read (0-based), or nil when they are not written right.
    func chosen() -> [Int]? {
        if scope == .whole { return Array(0..<pdf.pageCount) }
        guard let range = PdfDocument.parseRange(pages), !range.isEmpty, range.allSatisfy({ (1...pdf.pageCount).contains($0) }) else { return nil }
        var seen = Set<Int>()
        return range.filter { seen.insert($0).inserted }.map { $0 - 1 }
    }
}

@MainActor @Observable final class Workspace {
    static let shared = Workspace()

    enum Place { case home, settings, pdf(PdfChoice), document(Document), book(Conversion) }

    private(set) var place = Place.home
    private(set) var step = Step.open
    var message = ""  // a string key, shown on the first screen

    func home() {
        place = .home
        step = .open
    }

    func settings() { place = .settings }

    func go(_ step: Step) {
        if step == .open { home() } else { self.step = step }
    }

    func available(_ step: Step) -> Bool {
        switch place {
        case .home, .settings: step == .open
        case .pdf: step == .open || step == .read
        case .document(let d): step == .open || step == .read || !d.lines.isEmpty
        case .book(let b): step == .check ? !b.checkPages.isEmpty : true
        }
    }

    /// An image or a PDF file.
    func open(_ url: URL) {
        message = ""
        if url.pathExtension.lowercased() == "pdf" {
            guard let pdf = try? PdfDocument(url: url), pdf.pageCount > 0 else { return fail("error_pdf") }
            place = .pdf(PdfChoice(url: url, pdf: pdf))
            step = .read
            return
        }
        guard let data = try? Data(contentsOf: url) else { return fail("error_open") }
        open(data, title: url.deletingPathExtension().lastPathComponent)
    }

    func open(_ data: Data, title: String) {
        guard let d = Documents.shared.add(data, title: title) else { return fail("error_open") }
        open(d)
    }

    private func fail(_ key: String) {
        home()
        message = key
    }

    /// Where the user left it: to read, to check, or to export.
    func open(_ d: Document) {
        guard d.loadImage() else { return fail("error_open") }
        if d.lines.isEmpty { d.status = "read_hint" }
        place = .document(d)
        step = d.lines.isEmpty ? .read : d.left > 0 && !d.exported ? .check : .export
    }

    func open(_ b: Conversion) {
        place = .book(b)
        step = b.state != .read ? .read : b.left > 0 && b.written.isEmpty ? .check : .export
    }

    func read(_ d: Document, selected: Bool) {
        d.read(selected: selected) {
            guard case .document(let open) = self.place, open === d else { return }
            self.step = d.left > 0 ? .check : .export
        }
    }

    /// The choice made for a PDF: one page as an image, or a book.
    func start(_ c: PdfChoice) {
        if c.scope == .one {
            guard let image = c.image, let d = Documents.shared.add(image, title: c.name + " · " + S.t("page") + " " + S.t("{0}", c.page)) else { return }
            open(d)
            return
        }
        guard let pages = c.chosen() else {
            c.pagesWrong = true
            return
        }
        guard let b = try? Conversion.new(pdf: c.url, title: c.name, pages: pages) else { return fail("error_pdf") }
        Conversions.shared.add(b)
        place = .book(b)
        step = .read
    }

    func delete(_ d: Document) { Documents.shared.delete(d) }
}

/// The app's one window or screen.
struct WorkspaceView: View {
    /// Wide: the page stands next to its text. Narrow (a phone held upright): one below the other.
    @ViewState private var wide = true
    private var work: Workspace { .shared }
    private var language: Language { .shared }

    var body: some View {
        VStack(spacing: 0) {
            header
            Rectangle().fill(Palette.line).frame(height: 1)
            content.frame(maxWidth: .infinity, maxHeight: .infinity)
        }
        .background(Palette.background)
        .foregroundStyle(Palette.text)
        .tint(Palette.accent)
        .onGeometryChange(for: Bool.self) { $0.size.width > 700 } action: { wide = $0 }
        .modifier(ModelUpdateDialogs())
        .environment(\.layoutDirection, language.fa ? .rightToLeft : .leftToRight)
        .environment(\.locale, Locale(identifier: language.fa ? "fa" : "en"))
        .preferredColorScheme(language.theme == "light" ? .light : language.theme == "dark" ? .dark : nil)
    }

    private var title: String {
        switch work.place {
        case .home: S.t("app_name")
        case .settings: S.t("settings")
        case .pdf(let c): c.name
        case .document(let d): d.title
        case .book(let b): b.title
        }
    }

    private var isHome: Bool { if case .home = work.place { true } else { false } }
    private var isSettings: Bool { if case .settings = work.place { true } else { false } }

    private var steps: some View {
        StepBar(current: work.step, available: work.available, go: work.go)
    }

    private var header: some View {
        VStack(spacing: 10) {
            HStack(spacing: 10) {
                if !isHome {
                    Button { work.home() } label: { Image(systemName: "chevron.backward").frame(width: 28, height: 28) }
                        .buttonStyle(LinkButton()).help(S.t("back")).accessibilityLabel(S.t("back"))
                }
                Text(title).font(.headline).lineLimit(1).truncationMode(.middle)
                Spacer(minLength: 8)
                if wide && !isSettings {
                    steps
                    Spacer(minLength: 8)
                }
                if !isSettings {
                    Button { work.settings() } label: { Image(systemName: "gearshape").frame(width: 28, height: 28) }
                        .buttonStyle(LinkButton()).help(S.t("settings")).accessibilityLabel(S.t("settings"))
                }
            }
            if !wide && !isSettings { steps }
        }
        .padding(.horizontal, 16).padding(.vertical, 10)
        .background(Palette.card)
    }

    @ViewBuilder private var content: some View {
        switch work.place {
        case .home: HomeView(wide: wide)
        case .settings: SettingsView()
        case .pdf(let c): PdfChoiceView(choice: c, wide: wide)
        case .document(let d):
            switch work.step {
            case .check: CheckView(item: d, wide: wide, toExport: { work.go(.export) }).id(d.id)
            case .export: DocumentExportView(document: d, wide: wide)
            default: DocumentReadView(document: d)
            }
        case .book(let b):
            switch work.step {
            case .check: CheckView(item: b, wide: wide, toExport: { work.go(.export) }).id(b.id)
            case .export: BookExportView(book: b)
            default: BookReadView(book: b)
            }
        }
    }
}

/// The first screen: open something, or go on with something.
struct HomeView: View {
    let wide: Bool
    private var work: Workspace { .shared }

    private enum Entry {
        case document(Document), book(Conversion)
        @MainActor var id: String { switch self { case .document(let d): d.id; case .book(let b): b.id } }  // the time it was made
        @MainActor var finished: Bool {
            switch self {
            case .document(let d): !d.lines.isEmpty && (d.exported || d.left == 0)
            case .book(let b): !b.written.isEmpty
            }
        }
    }

    var body: some View {
        let all = (Documents.shared.all.map(Entry.document) + Conversions.shared.all.map(Entry.book)).sorted { $0.id > $1.id }
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                AppUpdateOffer()
                SourceButtons()
                if !work.message.isEmpty { Text(S.t(work.message)).foregroundStyle(Palette.check) }
                if all.isEmpty { Text(S.t("home_empty")).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true) }
                section("unfinished", all.filter { !$0.finished })
                section("finished", all.filter(\.finished))
            }
            .padding(wide ? 24 : 16)
            .frame(maxWidth: 760, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }

    @ViewBuilder private func section(_ title: String, _ entries: [Entry]) -> some View {
        if !entries.isEmpty {
            Text(S.t(title)).font(.headline).padding(.top, 8)
            VStack(spacing: 0) {
                ForEach(Array(entries.enumerated()), id: \.element.id) { k, e in
                    if k > 0 { Rectangle().fill(Palette.line).frame(height: 1) }
                    row(e)
                }
            }
            .background(Palette.card, in: RoundedRectangle(cornerRadius: 9))
            .overlay(RoundedRectangle(cornerRadius: 9).stroke(Palette.line))
        }
    }

    private func row(_ e: Entry) -> some View {
        HStack(spacing: 12) {
            Button {
                switch e { case .document(let d): work.open(d); case .book(let b): work.open(b) }
            } label: {
                HStack(spacing: 12) {
                    Image(systemName: icon(e)).foregroundStyle(Palette.accent).frame(width: 26)
                    VStack(alignment: .leading, spacing: 3) {
                        Text(title(e)).fontWeight(.medium).lineLimit(1)
                        Text(detail(e)).font(.callout).foregroundStyle(toCheck(e) ? Palette.check : Palette.muted).lineLimit(2)
                    }
                    Spacer(minLength: 4)
                    Text(S.t(e.finished ? "open" : "go_on")).foregroundStyle(Palette.accent).font(.callout.weight(.medium))
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            Menu {
                Button(S.t("delete"), role: .destructive) {
                    switch e { case .document(let d): work.delete(d); case .book(let b): Conversions.shared.delete(b) }
                }
            } label: { Image(systemName: "ellipsis").frame(width: 24, height: 28).contentShape(Rectangle()) }
                .menuStyle(.button).buttonStyle(LinkButton()).menuIndicator(.hidden).fixedSize()
                .accessibilityLabel(S.t("delete"))
        }
        .padding(.horizontal, 14).padding(.vertical, 11)
    }

    private func icon(_ e: Entry) -> String { if case .book = e { "book.closed" } else { "doc.text.image" } }
    private func title(_ e: Entry) -> String { switch e { case .document(let d): d.title; case .book(let b): b.title } }

    private func toCheck(_ e: Entry) -> Bool {
        if e.finished { return false }
        switch e {
        case .document(let d): return d.left > 0
        case .book(let b): return b.state == .read && b.left > 0
        }
    }

    private func detail(_ e: Entry) -> String {
        switch e {
        case .document(let d):
            if d.lines.isEmpty { return S.t("not_read") }
            return d.left > 0 && !d.exported ? S.toCheck(d.left) : S.t("lines_read", d.lines.count)
        case .book(let b):
            if !b.written.isEmpty { return b.written.map(BookExportView.name).joined(separator: S.fa ? "، " : ", ") }
            let status = BookReadView.status(b)
            return b.left > 0 ? status + " · " + S.toCheck(b.left) : status
        }
    }
}
