// Shared by the macOS and iOS apps: the Read and Export steps of an image and of a book, and the choice for a PDF.
import KetabCore
import SwiftUI
import UniformTypeIdentifiers

// MARK: an image

struct DocumentReadView: View {
    @Bindable var document: Document
    private var work: Workspace { .shared }

    var body: some View {
        VStack(spacing: 0) {
            PageCanvas(image: document.image, selection: $document.selection)
            VStack(spacing: 10) {
                Text(document.status.isEmpty ? " " : S.t(document.status)).font(.callout).foregroundStyle(Palette.muted)
                    .multilineTextAlignment(.center).fixedSize(horizontal: false, vertical: true)
                HStack(spacing: 10) {
                    Button(S.t("read_page")) { work.read(document, selected: false) }.buttonStyle(MainButton())
                        .disabled(!document.canReadPage).keyboardShortcut(.defaultAction)
                    Button(S.t("read_selection")) { work.read(document, selected: true) }.buttonStyle(SideButton())
                        .disabled(!document.canReadSelection)
                    if document.busy { ProgressView().controlSize(.small) }
                }
            }
            .padding(14)
        }
    }
}

struct DocumentExportView: View {
    @Bindable var document: Document
    let wide: Bool
    @ViewState private var saving = false
    @ViewState private var status = ""

    var body: some View {
        HStack(spacing: 0) {
            if wide {
                PageCanvas(image: document.image, lines: document.checkLines(0), pick: { id in
                    Clipboard.copy(document.lines[id].text)
                    status = "line_copied"
                })
            }
            VStack(alignment: .leading, spacing: 12) {
                if document.left > 0 { Text(S.t("export_unchecked", document.left)).font(.callout).foregroundStyle(Palette.check) }
                TextEditor(text: $document.text)
                    .font(.system(size: 18)).scrollContentBackground(.hidden).padding(8)
                    .background(Palette.card, in: RoundedRectangle(cornerRadius: 9))
                    .overlay(RoundedRectangle(cornerRadius: 9).stroke(Palette.line))
                    .reading(document.text)
                HStack(spacing: 10) {
                    Button(S.t("copy")) {
                        Clipboard.copy(document.text)
                        exported("copied")
                    }.buttonStyle(MainButton())
                    #if os(iOS)
                    ShareLink(item: document.text) { Text(S.t("share")) }.buttonStyle(SideButton())
                        .simultaneousGesture(TapGesture().onEnded { exported("") })
                    #endif
                    Button(S.t("save")) { saving = true }.buttonStyle(SideButton())
                    Text(status.isEmpty ? "" : S.t(status)).foregroundStyle(Palette.muted).font(.callout)
                }
                .disabled(document.text.isEmpty)
                if !document.summary.isEmpty { Text(document.summary).font(.callout).foregroundStyle(Palette.muted) }
            }
            .padding(wide ? 20 : 16)
            .frame(maxWidth: wide ? 460 : .infinity)
        }
        .onChange(of: document.text) { document.save() }
        .fileExporter(isPresented: $saving, document: TextFile(text: document.text), contentType: .plainText, defaultFilename: document.title) { result in
            if case .success = result { exported("saved") } else { status = "save_failed" }
        }
    }

    private func exported(_ status: String) {
        self.status = status
        document.exported = true
        document.save()
    }
}

/// The text read, as a file to save.
struct TextFile: FileDocument {
    static let readableContentTypes: [UTType] = [.plainText]
    var text: String
    init(text: String) { self.text = text }
    init(configuration: ReadConfiguration) throws {
        text = String(decoding: configuration.file.regularFileContents ?? Data(), as: UTF8.self)
    }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: Data(text.utf8)) }
}

enum Clipboard {
    @MainActor static func copy(_ text: String) {
        #if os(macOS)
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        #else
        UIPasteboard.general.string = text
        #endif
    }
}

// MARK: a PDF, before reading

struct PdfChoiceView: View {
    @Bindable var choice: PdfChoice
    let wide: Bool
    private var pack: ModelPack { .shared }

    var body: some View {
        let layout = wide ? AnyLayout(HStackLayout(spacing: 0)) : AnyLayout(VStackLayout(spacing: 0))
        layout {
            PageCanvas(image: choice.image).frame(minHeight: 140)
            ScrollView { form.padding(wide ? 20 : 16) }.frame(width: wide ? 400 : nil).frame(maxHeight: wide ? .infinity : 400)
        }
    }

    private var form: some View {
        VStack(alignment: .leading, spacing: 14) {
            Text(S.t("pdf_title")).font(.headline)
            VStack(alignment: .leading, spacing: 12) {
                radio(.whole, S.t("pdf_whole", choice.pdf.pageCount))
                radio(.some, S.t("pdf_some"))
                if choice.scope == .some {
                    TextField(S.t("pdf_pages_hint"), text: $choice.pages).textFieldStyle(.roundedBorder).padding(.leading, 28)
                    if choice.pagesWrong {
                        Text(S.t("book_pages_bad", choice.pdf.pageCount)).font(.callout).foregroundStyle(Palette.check).padding(.leading, 28)
                    }
                }
                radio(.one, S.t("pdf_one"))
                if choice.scope == .one && choice.pdf.pageCount > 1 {
                    Stepper(value: $choice.page, in: 1...choice.pdf.pageCount) {
                        Text("\(S.t("page")) \(S.t("check_count", choice.page, choice.pdf.pageCount))").monospacedDigit()
                    }
                    .padding(.leading, 28)
                }
            }
            .card()
            if choice.scope == .one {
                Button(S.t("pdf_open_page")) { Workspace.shared.start(choice) }.buttonStyle(MainButton())
                    .disabled(choice.image == nil).keyboardShortcut(.defaultAction)
            } else {
                VStack(alignment: .leading, spacing: 6) {
                    Text(S.t("book_name")).font(.callout).foregroundStyle(Palette.muted)
                    TextField("", text: $choice.title).textFieldStyle(.roundedBorder)
                }
                if pack.state == .ready {
                    Button(S.t("pdf_start")) { Workspace.shared.start(choice) }.buttonStyle(MainButton()).keyboardShortcut(.defaultAction)
                } else {
                    BookModelsRows().card()
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private func radio(_ scope: PdfChoice.Scope, _ label: String) -> some View {
        Button { choice.scope = scope } label: {
            HStack(spacing: 10) {
                Image(systemName: choice.scope == scope ? "largecircle.fill.circle" : "circle").foregroundStyle(Palette.accent)
                Text(label)
                Spacer(minLength: 0)
            }
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(choice.scope == scope ? .isSelected : [])
    }
}

/// The book models: asked for once, at the first book; then in Settings.
struct BookModelsRows: View {
    private var pack: ModelPack { .shared }
    @ViewState private var choosing = false

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            switch pack.state {
            case .ready:
                Text(S.t("book_models_ready", S.mb(pack.size)))
                Button(S.t("book_models_delete")) {
                    Conversions.shared.unload()
                    pack.delete()
                }
                .buttonStyle(SideButton()).disabled(Conversions.shared.isBusy)
            case .downloading:
                ProgressView(value: Double(pack.done), total: Double(max(1, pack.total)))
                Text(S.t("book_models_progress", S.mb(pack.done), S.mb(pack.total))).monospacedDigit()
                Button(S.t("cancel")) { pack.cancel() }.buttonStyle(SideButton())
            case .missing, .failed:
                if pack.state == .failed { Text(S.t(pack.error)).foregroundStyle(Palette.check) }
                Text(S.t("book_models_missing", S.mb(pack.size))).fixedSize(horizontal: false, vertical: true)
                Text(S.t("book_models_notice", S.mb(pack.size))).font(.callout).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true)
                HStack(spacing: 10) {
                    Button(S.t("book_models_download")) { pack.download() }.buttonStyle(MainButton())
                    Button(S.t("book_models_from_file")) { choosing = true }.buttonStyle(SideButton())
                }
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .fileImporter(isPresented: $choosing, allowedContentTypes: [.zip]) { result in
            // read in the background after this returns: keep access to the file until the app quits
            if case .success(let url) = result {
                _ = url.startAccessingSecurityScopedResource()
                pack.installFile(url)
            }
        }
    }
}

// MARK: a book

struct BookReadView: View {
    let book: Conversion
    private var work: Workspace { .shared }
    private var conversions: Conversions { .shared }

    static func status(_ b: Conversion) -> String {
        let total = b.pages.count
        switch b.state {
        case .running:
            let left = b.secondsPerPage > 0
                ? " · " + S.t("book_minutes_left", max(1, Int((Double(total - b.done) * b.secondsPerPage / 60).rounded(.up)))) : ""
            return S.t("book_reading", min(total, b.done + 1), total) + left
        case .waiting: return S.t("book_waiting")
        case .failed: return S.t("book_failed")
        case .stopped: return S.t("book_stopped", b.done, total)
        case .read: return S.t("book_all_read", total)
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 10) {
                    Text(Self.status(book)).font(.headline).fixedSize(horizontal: false, vertical: true)
                    if book.state != .read { ProgressView(value: Double(book.done), total: Double(max(1, book.pages.count))) }
                    HStack(spacing: 10) {
                        if book.state == .read {
                            Button(book.left > 0 ? S.toCheck(book.left) : S.t("to_export")) { work.go(book.left > 0 ? .check : .export) }.buttonStyle(MainButton())
                        } else if book.left > 0 {
                            Button("\(S.t("book_check_now")) (\(S.t("{0}", book.left)))") { work.go(.check) }.buttonStyle(MainButton())
                        }
                        if book.state == .running || book.state == .waiting { Button(S.t("book_stop")) { conversions.stop(book) }.buttonStyle(SideButton()) }
                        if (book.state == .stopped || book.state == .failed) && ModelPack.shared.state == .ready {
                            Button(S.t("book_resume")) { conversions.start(book) }.buttonStyle(SideButton())
                        }
                    }
                    #if os(iOS)
                    if book.state == .running { Text(S.t("book_keep_open")).font(.footnote).foregroundStyle(Palette.muted) }
                    #endif
                }
                .card()
                if (book.state == .stopped || book.state == .failed) && ModelPack.shared.state != .ready { BookModelsRows().card() }
                if book.left > 0 && book.state != .read { Text(S.t("book_legend")).font(.callout).foregroundStyle(Palette.muted) }
                let reading = book.state == .running ? book.pages.first { !book.isRead($0) } : nil
                LazyVGrid(columns: [GridItem(.adaptive(minimum: 48), spacing: 8)], spacing: 8) {
                    ForEach(book.pages, id: \.self) { p in
                        PageTile(number: p + 1, state: book.left(p) > 0 ? .check : book.isRead(p) ? .read : p == reading ? .reading : .waiting)
                    }
                }
            }
            .padding(20)
            .frame(maxWidth: 760, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }
}

struct BookExportView: View {
    let book: Conversion
    @ViewState private var formats: Set<BookFormat> = [.docx, .epub, .pdf]

    static let all: [BookFormat] = [.docx, .epub, .pdf, .markdown, .text]
    @MainActor static func name(_ f: BookFormat) -> String {
        switch f {
        case .docx: S.t("book_format_docx")
        case .epub: S.t("book_format_epub")
        case .pdf: S.t("book_format_pdf")
        case .markdown: S.t("book_format_markdown")
        case .text: S.t("book_format_text")
        }
    }

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                Text(S.t("export_what")).font(.headline)
                if book.left > 0 { Text(S.t("export_unchecked", book.left)).foregroundStyle(Palette.check) }
                VStack(alignment: .leading, spacing: 12) {
                    ForEach(Self.all, id: \.self) { f in
                        Button { if formats.contains(f) { formats.remove(f) } else { formats.insert(f) } } label: {
                            HStack(spacing: 10) {
                                Image(systemName: formats.contains(f) ? "checkmark.square.fill" : "square").foregroundStyle(Palette.accent)
                                Text(Self.name(f))
                                Spacer(minLength: 0)
                            }
                            .contentShape(Rectangle())
                        }
                        .buttonStyle(.plain)
                        .accessibilityAddTraits(formats.contains(f) ? .isSelected : [])
                    }
                }
                .card()
                HStack(spacing: 12) {
                    Button(formats.count == 1 ? S.t("export_make_one") : S.t("export_make", formats.count)) { book.write(formats) }
                        .buttonStyle(MainButton()).disabled(book.state != .read || book.writing || formats.isEmpty).keyboardShortcut(.defaultAction)
                    if book.writing {
                        ProgressView().controlSize(.small)
                        Text(S.t("book_writing")).foregroundStyle(Palette.muted)
                    }
                }
                Text(S.t(book.state == .read ? "export_again" : "export_unread")).font(.callout).foregroundStyle(Palette.muted)
                    .fixedSize(horizontal: false, vertical: true)
                if book.writeFailed { Text(S.t("export_failed")).foregroundStyle(Palette.check) }
                if !book.written.isEmpty && !book.writing { made.card() }
            }
            .padding(20)
            .frame(maxWidth: 760, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }

    private var made: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(S.t("export_done")).fontWeight(.semibold)
            ForEach(book.files, id: \.self) { file in
                #if os(macOS)
                Button(file.lastPathComponent) { NSWorkspace.shared.open(file) }.buttonStyle(LinkButton())
                #else
                ShareLink(item: file) { Text(file.lastPathComponent) }.buttonStyle(LinkButton())
                #endif
            }
            #if os(macOS)
            Text(book.output.path).font(.callout).foregroundStyle(Palette.muted).textSelection(.enabled)
            Button(S.t("book_open_folder")) { NSWorkspace.shared.open(book.output) }.buttonStyle(SideButton())
            #else
            Text(S.t("book_files_hint", book.output.lastPathComponent)).font(.footnote).foregroundStyle(Palette.muted)
            ShareLink(items: book.files) { Text(S.t("book_open_folder")) }.buttonStyle(SideButton())
            #endif
        }
    }
}
