import AppKit
import KetabCore
import Observation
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
    static let lowConfidence: Float = 0.85  // as in the Android and Windows apps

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
    private var name = "text"
    private var shown = 0  // counts the images shown, to drop a reading of one no longer shown

    var canReadSelection: Bool { !busy && gray != nil && (selection.map { $0.width > 4 && $0.height > 4 } ?? false) }
    var canReadPage: Bool { !busy && gray != nil }

    func pick(pdf: Bool) {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = pdf ? [.pdf] : [.image]
        if panel.runModal() == .OK, let url = panel.url { open(url) }
    }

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

    func paste() {
        let board = NSPasteboard.general
        if let url = (board.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL])?.first {
            open(url)
            return
        }
        guard let image = NSImage(pasteboard: board), let tiff = image.tiffRepresentation else { return }
        name = "screenshot"
        showImage(tiff)
    }

    private func showImage(_ data: Data) {
        guard let (image, gray) = Images.load(data) else {
            status = "error_open"
            return
        }
        pdf = nil
        pageCount = 0
        show(image, gray)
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
        case .failure(let error):
            status = error.localizedDescription
        }
    }

    func copy(_ text: String, done: String) {
        if text.isEmpty { return }
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        status = done
    }

    func save() {
        let panel = NSSavePanel()
        panel.allowedContentTypes = [.plainText]
        panel.nameFieldStringValue = name + ".txt"
        guard panel.runModal() == .OK, let url = panel.url else { return }
        do {
            try text.write(to: url, atomically: true, encoding: .utf8)
            status = "saved"
        } catch {
            status = "save_failed"
        }
    }
}

struct ReadView: View {
    @Bindable var model: ReadModel

    var body: some View {
        VStack(spacing: 0) {
            toolbar.padding(10)
            Divider()
            HSplitView {
                PageCanvas(model: model)
                    .frame(minWidth: 360, maxWidth: .infinity, maxHeight: .infinity)
                textPane
                    .frame(minWidth: 300, idealWidth: 420, maxWidth: .infinity, maxHeight: .infinity)
            }
        }
        .dropDestination(for: URL.self) { urls, _ in
            guard let url = urls.first else { return false }
            model.open(url)
            return true
        }
        .onPasteCommand(of: [.fileURL, .image, .png, .tiff]) { _ in model.paste() }
    }

    private var toolbar: some View {
        HStack(spacing: 8) {
            Button(S.t("open_image")) { model.pick(pdf: false) }
            Button(S.t("open_pdf")) { model.pick(pdf: true) }
            Button(S.t("paste")) { model.paste() }
            if model.pdf != nil {
                Divider().frame(height: 18)
                Text(S.t("page"))
                Stepper(value: $model.page, in: 1...max(1, model.pageCount)) {
                    Text(S.fa ? S.digits(String(model.page)) : String(model.page)).monospacedDigit().frame(minWidth: 28)
                }
                Text(S.t("of", model.pageCount)).foregroundStyle(.secondary)
            }
            Divider().frame(height: 18)
            Button(S.t("read_selection")) { model.read(selected: true) }
                .disabled(!model.canReadSelection)
                .buttonStyle(.borderedProminent)
            Button(S.t("read_page")) { model.read(selected: false) }
                .disabled(!model.canReadPage)
            if model.busy { ProgressView().controlSize(.small) }
            Text(model.status.isEmpty ? "" : S.t(model.status))
                .foregroundStyle(.secondary).lineLimit(2).font(.callout)
            Spacer()
        }
    }

    private var textPane: some View {
        VStack(alignment: .leading, spacing: 8) {
            ZStack(alignment: .topLeading) {
                TextEditor(text: $model.text)
                    .font(.system(size: 16))
                    .scrollContentBackground(.hidden)
                    .padding(6)
                if model.text.isEmpty {
                    Text(S.t("text_hint")).foregroundStyle(.tertiary).padding(12).allowsHitTesting(false)
                }
            }
            .background(Color(nsColor: .textBackgroundColor))
            .clipShape(RoundedRectangle(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).stroke(.quaternary))
            if !model.warning.isEmpty {
                Text(S.t(model.warning)).foregroundStyle(.red).font(.callout).fixedSize(horizontal: false, vertical: true)
            }
            HStack {
                Text(model.summary).foregroundStyle(.secondary).font(.callout)
                Spacer()
                Button(S.t("copy")) { model.copy(model.text, done: "copied") }.disabled(model.text.isEmpty)
                Button(S.t("save")) { model.save() }.disabled(model.text.isEmpty)
            }
        }
        .padding(10)
    }
}

/// The page, fitted into the view: drag to select, click a line to copy it. Lines read are outlined (red: check it).
struct PageCanvas: View {
    @Bindable var model: ReadModel

    var body: some View {
        GeometryReader { geo in
            if let image = model.image {
                let fit = Self.fit(CGSize(width: image.width, height: image.height), in: geo.size)
                ZStack(alignment: .topLeading) {
                    Color(nsColor: .underPageBackgroundColor)
                    Image(decorative: image, scale: 1).resizable().interpolation(.high)
                        .frame(width: fit.width, height: fit.height).offset(x: fit.minX, y: fit.minY)
                    Canvas { ctx, _ in
                        for line in model.lines {
                            let low = line.confidence < ReadModel.lowConfidence
                            ctx.stroke(Path(view(line.box, fit, image)), with: .color(low ? Color(red: 0.83, green: 0.18, blue: 0.18) : Color(red: 0.09, green: 0.47, blue: 0.49).opacity(0.7)),
                                       lineWidth: low ? 2 : 1.5)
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
                    if hypot(g.translation.width, g.translation.height) < 4 { return }
                    let a = pixel(g.startLocation, fit, image), b = pixel(g.location, fit, image)
                    model.selection = CGRect(x: min(a.x, b.x), y: min(a.y, b.y), width: abs(a.x - b.x), height: abs(a.y - b.y))
                }.onEnded { g in
                    if hypot(g.translation.width, g.translation.height) >= 4 { return }
                    let p = pixel(g.location, fit, image)
                    if let line = model.lines.first(where: { $0.box.insetBy(dx: -3, dy: -3).contains(p) }) {
                        model.copy(line.text, done: "line_copied")
                    } else {
                        model.selection = nil
                    }
                })
            } else {
                ZStack {
                    Color(nsColor: .underPageBackgroundColor)
                    Text(S.t("empty_read")).foregroundStyle(.secondary).multilineTextAlignment(.center).frame(maxWidth: 420).padding(24)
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
