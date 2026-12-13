import KetabCore
import Observation
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

/// One line read, and where it is on the page (image pixels).
struct LineBox: Sendable {
    let text: String
    let confidence: Float
    let box: CGRect
}

/// The Read tab's state: the open image or PDF page, the selection, what was read.
@MainActor @Observable final class ReadModel {
    static let lowConfidence: Float = 0.85  // as in the other apps

    var image: CGImage?
    var gray: Gray?
    var pdf: PdfDocument?
    var pageCount = 0
    var page = 1 {
        didSet { if page != oldValue { showPdfPage(page - 1) } }
    }
    var selection: CGRect?  // image pixels
    var lines: [LineBox] = []
    var text = ""
    var summary = ""
    var warning = ""
    var status = ""  // a string key, or an error message
    var busy = false
    var showText = false
    var name = "text"
    private var shown = 0  // counts the images shown, to drop a reading of one no longer shown

    var canReadSelection: Bool { !busy && gray != nil && (selection.map { $0.width > 4 && $0.height > 4 } ?? false) }
    var canReadPage: Bool { !busy && gray != nil }

    /// A file from Files or from another app (a copy in the app's temporary folder).
    func open(_ url: URL) {
        name = url.deletingPathExtension().lastPathComponent
        if url.pathExtension.lowercased() == "pdf" {
            do {
                let doc = try PdfDocument(url: url)
                pdf = doc
                pageCount = doc.pageCount
                if page == 1 { showPdfPage(0) } else { page = 1 }
            } catch {
                status = "error_pdf"
            }
            return
        }
        guard let data = try? Data(contentsOf: url) else {
            status = "error_open"
            return
        }
        showImage(data)
    }

    func open(photo: UIImage) {
        name = "photo"
        guard let (image, gray) = Images.load(photo) else {
            status = "error_open"
            return
        }
        closePdf()
        show(image, gray)
    }

    func open(data: Data, name: String) {
        self.name = name
        showImage(data)
    }

    func paste() {
        let board = UIPasteboard.general
        if let url = board.url, url.isFileURL {
            open(url)
        } else if let image = board.image {
            open(photo: image)
            name = "screenshot"
        }
    }

    private func showImage(_ data: Data) {
        guard let (image, gray) = Images.load(data) else {
            status = "error_open"
            return
        }
        closePdf()
        show(image, gray)
    }

    private func closePdf() {
        pdf = nil
        pageCount = 0
    }

    private func showPdfPage(_ index: Int) {
        guard let pdf else { return }
        Task.detached {
            let rendered = try? pdf.render(index).0
            await MainActor.run {
                guard pdf === self.pdf, index == self.page - 1 else { return }  // another file or page meanwhile
                guard let rendered, let image = Images.cgImage(rendered) else {
                    self.status = "error_pdf"
                    return
                }
                self.show(image, rendered.gray)
            }
        }
    }

    private func show(_ image: CGImage, _ gray: Gray) {
        shown += 1
        self.image = image
        self.gray = gray
        selection = nil
        lines = []
        text = ""
        summary = ""
        warning = ""
        status = "select_hint"
    }

    func read(selected: Bool) {
        guard let gray, !busy else { return }
        let area = selected ? selection : nil
        if !selected { selection = nil }
        busy = true
        status = Reader.shared.isLoaded ? "reading" : "loading_model"
        CrashLog.note(Reader.shared.isLoaded ? "reading an image" : "loading the reader model, then reading an image")
        let started = Date()
        let shown = shown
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
            await MainActor.run { self.finish(result, shown, Date().timeIntervalSince(started)) }
        }
    }

    nonisolated static func box(_ l: ReadLine, _ dx: Int, _ dy: Int) -> LineBox {
        LineBox(text: l.recognition.text, confidence: l.recognition.confidence,
                box: CGRect(x: l.left + dx, y: l.top + dy, width: l.right - l.left, height: l.bottom - l.top))
    }

    private func finish(_ result: Result<[LineBox], Error>, _ shown: Int, _ seconds: Double) {
        busy = false
        CrashLog.note("idle")
        if case .failure(let error) = result { CrashLog.record("Reading failed", String(describing: error)) }
        guard shown == self.shown else { return }  // another image was opened meanwhile
        switch result {
        case .success(let found):
            lines = found
            text = found.map(\.text).joined(separator: "\n")
            let total = found.reduce(0.0) { $0 + Double($1.confidence) }
            let confidence = found.isEmpty ? 0 : Int((100 * total / Double(found.count)).rounded())
            summary = S.t("text_summary", found.count, confidence, seconds)
            let unsure = found.contains { $0.confidence < Self.lowConfidence }
            warning = found.isEmpty ? "nothing_found" : (unsure ? "low_confidence" : "")
            status = ""
            showText = true
        case .failure(let error):
            status = error.localizedDescription
        }
    }

    func copy(_ text: String, done: String) {
        if text.isEmpty { return }
        UIPasteboard.general.string = text
        status = done
    }
}

/// The text read, as a file to save or share.
struct TextFile: FileDocument {
    static let readableContentTypes: [UTType] = [.plainText]
    var text: String
    init(text: String) { self.text = text }
    init(configuration: ReadConfiguration) throws {
        text = String(decoding: configuration.file.regularFileContents ?? Data(), as: UTF8.self)
    }
    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper { FileWrapper(regularFileWithContents: Data(text.utf8)) }
}

struct ReadView: View {
    @Bindable var model: ReadModel
    @State private var photoItem: PhotosPickerItem?
    @State private var showCamera = false
    @State private var showFiles = false

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                PageCanvas(model: model)
                bottomBar
            }
            .navigationTitle(S.t("tab_read"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { sources }
            .sheet(isPresented: $model.showText) { TextSheet(model: model) }
            .fullScreenCover(isPresented: $showCamera) {
                CameraView { photo in model.open(photo: photo) }.ignoresSafeArea()
            }
            .fileImporter(isPresented: $showFiles, allowedContentTypes: [.image, .pdf]) { result in
                if case .success(let url) = result, let copy = try? Storage.copyIn(url) { model.open(copy) }
            }
            .onChange(of: photoItem) { _, item in
                guard let item else { return }
                Task {
                    if let data = try? await item.loadTransferable(type: Data.self) { model.open(data: data, name: "photo") }
                    photoItem = nil
                }
            }
        }
    }

    @ToolbarContentBuilder private var sources: some ToolbarContent {
        ToolbarItemGroup(placement: .topBarTrailing) {
            if CameraView.available {
                Button { showCamera = true } label: { Label(S.t("take_photo"), systemImage: "camera") }
            }
            let photos = S.t("choose_photo")  // the picker draws its label off the main actor
            PhotosPicker(selection: $photoItem, matching: .images) { Label(photos, systemImage: "photo") }
            Button { showFiles = true } label: { Label(S.t("open_file"), systemImage: "folder") }
            Button { model.paste() } label: { Label(S.t("paste"), systemImage: "doc.on.clipboard") }
        }
    }

    private var bottomBar: some View {
        VStack(spacing: 8) {
            if !model.status.isEmpty {
                Text(S.t(model.status)).font(.footnote).foregroundStyle(.secondary).multilineTextAlignment(.center)
            }
            if model.pdf != nil {
                Stepper(value: $model.page, in: 1...max(1, model.pageCount)) {
                    Text("\(S.t("page")) \(S.fa ? S.digits(String(model.page)) : String(model.page)) \(S.t("of", model.pageCount))")
                        .monospacedDigit()
                }
            }
            HStack {
                Button(S.t("read_selection")) { model.read(selected: true) }
                    .buttonStyle(.borderedProminent).disabled(!model.canReadSelection)
                Button(S.t("read_page")) { model.read(selected: false) }
                    .buttonStyle(.bordered).disabled(!model.canReadPage)
                if model.busy { ProgressView() }
                Spacer()
                if !model.text.isEmpty {
                    Button(S.t("show_text")) { model.showText = true }
                }
            }
        }
        .padding(.horizontal)
        .padding(.vertical, 10)
        .background(.bar)
    }
}

/// The text read: editable, with copy, share and save.
struct TextSheet: View {
    @Bindable var model: ReadModel
    @State private var saving = false

    var body: some View {
        NavigationStack {
            VStack(alignment: .leading, spacing: 8) {
                TextEditor(text: $model.text)
                    .font(.system(size: 18))
                    .environment(\.layoutDirection, .rightToLeft)
                if !model.warning.isEmpty {
                    Text(S.t(model.warning)).font(.footnote).foregroundStyle(.red)
                }
                Text(model.summary).font(.footnote).foregroundStyle(.secondary)
            }
            .padding()
            .navigationTitle(S.t("text_title"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button(S.t("done_button")) { model.showText = false } }
                ToolbarItemGroup(placement: .bottomBar) {
                    Button { model.copy(model.text, done: "copied") } label: { Label(S.t("copy"), systemImage: "doc.on.doc") }
                    ShareLink(item: model.text) { Label(S.t("share"), systemImage: "square.and.arrow.up") }
                    Button { saving = true } label: { Label(S.t("save"), systemImage: "square.and.arrow.down") }
                }
            }
            .fileExporter(isPresented: $saving, document: TextFile(text: model.text), contentType: .plainText,
                          defaultFilename: model.name) { result in
                if case .success = result { model.status = "saved" }
            }
        }
        .presentationDetents([.medium, .large])
        .presentationBackgroundInteraction(.enabled(upThrough: .medium))
    }
}

/// The page, fitted into the view: drag to select, tap a line to copy it. Lines read are outlined (red: check it).
struct PageCanvas: View {
    @Bindable var model: ReadModel

    var body: some View {
        GeometryReader { geo in
            if let image = model.image {
                let fit = Self.fit(CGSize(width: image.width, height: image.height), in: geo.size)
                ZStack(alignment: .topLeading) {
                    Color(uiColor: .secondarySystemBackground)
                    Image(decorative: image, scale: 1).resizable().interpolation(.high)
                        .frame(width: fit.width, height: fit.height).offset(x: fit.minX, y: fit.minY)
                    Canvas { ctx, _ in
                        for line in model.lines {
                            let low = line.confidence < ReadModel.lowConfidence
                            let color = low ? Color(red: 0.83, green: 0.18, blue: 0.18) : Color(red: 0.09, green: 0.47, blue: 0.49).opacity(0.7)
                            ctx.stroke(Path(view(line.box, fit, image)), with: .color(color), lineWidth: low ? 2 : 1.5)
                        }
                        if let s = model.selection {
                            let r = view(s, fit, image)
                            var outside = Path(CGRect(origin: .zero, size: geo.size))
                            outside.addRect(r)
                            ctx.fill(outside, with: .color(.black.opacity(0.4)), style: FillStyle(eoFill: true))
                            ctx.stroke(Path(r), with: .color(Color(red: 1, green: 0.78, blue: 0.34)), lineWidth: 2)
                        }
                    }
                    .allowsHitTesting(false)
                }
                .contentShape(Rectangle())
                .gesture(DragGesture(minimumDistance: 0).onChanged { g in
                    if hypot(g.translation.width, g.translation.height) < 6 { return }
                    let a = pixel(g.startLocation, fit, image), b = pixel(g.location, fit, image)
                    model.selection = CGRect(x: min(a.x, b.x), y: min(a.y, b.y), width: abs(a.x - b.x), height: abs(a.y - b.y))
                }.onEnded { g in
                    if hypot(g.translation.width, g.translation.height) >= 6 { return }
                    let p = pixel(g.location, fit, image)
                    if let line = model.lines.first(where: { $0.box.insetBy(dx: -4, dy: -4).contains(p) }) {
                        model.copy(line.text, done: "line_copied")
                    } else {
                        model.selection = nil
                    }
                })
            } else {
                ZStack {
                    Color(uiColor: .secondarySystemBackground)
                    VStack(spacing: 12) {
                        Image(systemName: "text.viewfinder").font(.system(size: 48)).foregroundStyle(.secondary)
                        Text(S.t("empty_read")).foregroundStyle(.secondary).multilineTextAlignment(.center)
                    }
                    .padding(32)
                }
            }
        }
        .environment(\.layoutDirection, .leftToRight)  // the page is a picture: never mirrored
    }

    static func fit(_ size: CGSize, in area: CGSize) -> CGRect {
        let scale = min(area.width / size.width, area.height / size.height)
        let w = size.width * scale, h = size.height * scale
        return CGRect(x: (area.width - w) / 2, y: (area.height - h) / 2, width: w, height: h)
    }

    private func view(_ r: CGRect, _ fit: CGRect, _ image: CGImage) -> CGRect {
        let s = fit.width / CGFloat(image.width)
        return CGRect(x: fit.minX + r.minX * s, y: fit.minY + r.minY * s, width: r.width * s, height: r.height * s)
    }

    private func pixel(_ p: CGPoint, _ fit: CGRect, _ image: CGImage) -> CGPoint {
        let s = CGFloat(image.width) / fit.width
        return CGPoint(x: min(max(0, (p.x - fit.minX) * s), CGFloat(image.width)), y: min(max(0, (p.y - fit.minY) * s), CGFloat(image.height)))
    }
}

/// The camera, for a photo of a page.
struct CameraView: UIViewControllerRepresentable {
    static var available: Bool { UIImagePickerController.isSourceTypeAvailable(.camera) }
    let taken: (UIImage) -> Void
    @Environment(\.dismiss) private var dismiss

    func makeUIViewController(context: Context) -> UIImagePickerController {
        let picker = UIImagePickerController()
        picker.sourceType = .camera
        picker.delegate = context.coordinator
        return picker
    }

    func updateUIViewController(_ controller: UIImagePickerController, context: Context) {}

    func makeCoordinator() -> Coordinator { Coordinator(self) }

    final class Coordinator: NSObject, UIImagePickerControllerDelegate, UINavigationControllerDelegate {
        let parent: CameraView
        init(_ parent: CameraView) { self.parent = parent }

        func imagePickerController(_ picker: UIImagePickerController, didFinishPickingMediaWithInfo info: [UIImagePickerController.InfoKey: Any]) {
            if let photo = info[.originalImage] as? UIImage { parent.taken(photo) }
            parent.dismiss()
        }

        func imagePickerControllerDidCancel(_ picker: UIImagePickerController) { parent.dismiss() }
    }
}
