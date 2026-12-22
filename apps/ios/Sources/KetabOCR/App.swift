import KetabCore
import PhotosUI
import SwiftUI
import UniformTypeIdentifiers

@main
struct KetabApp: App {
    @Environment(\.scenePhase) private var phase

    init() {
        OnnxSession.lowMemory = true  // phones: keep each model's memory near its weights
        CrashLog.start()
        _ = ActiveModels.shared  // gives up an update the app crashed with twice
        ModelUpdateUI.shared.weeklyCheck()
        AppUpdateUI.shared.weeklyCheck()
    }

    var body: some Scene {
        WindowGroup { MainView() }
            .onChange(of: phase) { _, phase in
                // the system ends apps in the background without notice: that is no crash
                if phase == .background { CrashLog.stop() } else if phase == .active { CrashLog.note("idle") }
            }
    }
}

struct MainView: View {
    static func manual(fa: Bool) -> URL {
        URL(string: "https://github.com/saeid-h/ketab-ocr-apps/blob/main/docs/manuals/ios/\(fa ? "fa" : "en").md")!
    }

    var body: some View {
        WorkspaceView()
            .onOpenURL { url in  // an image or a PDF opened with the app from Files or another app
                if let copy = try? Storage.copyIn(url) { Workspace.shared.open(copy) }
            }
            // reading a book stops when the phone locks: keep the screen on while one is read
            .onChange(of: Conversions.shared.isBusy, initial: true) { _, busy in UIApplication.shared.isIdleTimerDisabled = busy }
            .task { await scripted() }
    }

    /// For the screenshot tool (tools/screenshots.sh, on the Simulator): KETAB_OCR_OPEN opens a file; for a PDF KETAB_OCR_PAGE picks one
    /// page, KETAB_OCR_BOOK=title reads the whole book. KETAB_OCR_STEP says how far to go: read, check or export (which
    /// also makes a book's files), or demo (an image: read, a while at check, export); KETAB_OCR_SETTINGS=1 shows the settings.
    private func scripted() async {
        let env = ProcessInfo.processInfo.environment
        func wait(_ done: () -> Bool) async { while !done() { try? await Task.sleep(for: .milliseconds(200)) } }
        let work = Workspace.shared
        if env["KETAB_OCR_SETTINGS"] != nil { return work.settings() }
        guard let path = env["KETAB_OCR_OPEN"] else { return }
        work.open(URL(fileURLWithPath: path))
        let step: Step = switch env["KETAB_OCR_STEP"] { case "check", "demo": .check; case "export": .export; default: .read }
        if case .pdf(let choice) = work.place {
            if let page = env["KETAB_OCR_PAGE"].flatMap(Int.init) {
                choice.scope = .one
                choice.page = page
                try? await Task.sleep(for: .seconds(1))  // the page drawn
                work.start(choice)
            } else if let title = env["KETAB_OCR_BOOK"] {
                choice.title = title
                work.start(choice)
                guard case .book(let book) = work.place, step != .read else { return }
                await wait { book.state == .read }
                if step == .export {
                    book.write([.docx, .epub, .pdf])
                    await wait { !book.writing }
                }
                work.go(step)
            }
        }
        if case .document(let d) = work.place, env["KETAB_OCR_STEP"] != nil, step != .read {
            work.read(d, selected: false)
            await wait { !d.busy }
            work.go(step)
            guard env["KETAB_OCR_STEP"] == "demo" else { return }  // on to the text, for the demo GIF
            try? await Task.sleep(for: .seconds(4))
            work.go(.export)
        }
    }
}

/// The first screen's buttons.
struct SourceButtons: View {
    @State private var photoItem: PhotosPickerItem?
    @State private var showPhotos = false
    @State private var showCamera = false
    @State private var showFiles = false
    @State private var types: [UTType] = [.image]

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            if CameraView.available { big("take_photo", "camera") { showCamera = true } }
            HStack(spacing: 10) {
                big("choose_image", "photo") { showPhotos = true }
                big("open_pdf", "doc.richtext") { pick([.pdf]) }
            }
            HStack(spacing: 18) {
                Button(S.t("open_files")) { pick([.image, .pdf]) }
                Button(S.t("paste"), action: paste)
            }
            .buttonStyle(LinkButton())
        }
        .photosPicker(isPresented: $showPhotos, selection: $photoItem, matching: .images)
        .fullScreenCover(isPresented: $showCamera) {
            CameraView { photo in if let data = photo.jpegData(compressionQuality: 0.95) { Workspace.shared.open(data, title: S.t("photo")) } }.ignoresSafeArea()
        }
        .fileImporter(isPresented: $showFiles, allowedContentTypes: types) { result in
            if case .success(let url) = result, let copy = try? Storage.copyIn(url) { Workspace.shared.open(copy) }
        }
        .onChange(of: photoItem) { _, item in
            guard let item else { return }
            Task {
                if let data = try? await item.loadTransferable(type: Data.self) { Workspace.shared.open(data, title: S.t("photo")) }
                photoItem = nil
            }
        }
    }

    private func pick(_ types: [UTType]) {
        self.types = types
        showFiles = true
    }

    private func big(_ key: String, _ icon: String, _ action: @escaping () -> Void) -> some View {
        Button(action: action) { Label(S.t(key), systemImage: icon).frame(maxWidth: .infinity) }.buttonStyle(MainButton())
    }

    private func paste() {
        let board = UIPasteboard.general
        if let url = board.url, url.isFileURL {
            Workspace.shared.open(url)
        } else if let data = board.image?.pngData() {
            Workspace.shared.open(data, title: S.t("screenshot"))
        }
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
