import AppKit
import KetabCore
import SwiftUI
import UniformTypeIdentifiers

@main
struct KetabApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    init() {
        CrashLog.start()
        _ = ActiveModels.shared  // gives up an update the app crashed with twice
        ModelUpdateUI.shared.weeklyCheck()
        AppUpdateUI.shared.weeklyCheck()
    }

    var body: some Scene {
        Window("Ketab OCR", id: "main") {
            MainView()
        }
        .defaultSize(width: 1180, height: 760)
        .commands {
            CommandGroup(replacing: .newItem) {}
            CommandGroup(replacing: .help) {
                Button("Ketab OCR Help") { NSWorkspace.shared.open(MainView.manual(fa: Language.shared.fa)) }
            }
        }
    }
}

final class AppDelegate: NSObject, NSApplicationDelegate {
    func applicationDidFinishLaunching(_ notification: Notification) {
        NSApp.setActivationPolicy(.regular)  // also when run from a build folder, outside an app bundle
        NSApp.activate()
    }

    func applicationWillTerminate(_ notification: Notification) {
        Documents.shared.forgetUnkept()
        CrashLog.stop()
    }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }
}

struct MainView: View {
    static func manual(fa: Bool) -> URL {
        URL(string: "https://github.com/saeid-h/ketab-ocr-apps/blob/main/docs/manuals/macos/\(fa ? "fa" : "en").md")!
    }

    var body: some View {
        WorkspaceView()
            .frame(minWidth: 860, minHeight: 560)
            .dropDestination(for: URL.self) { urls, _ in
                guard let url = urls.first else { return false }
                Workspace.shared.open(url)
                return true
            }
            .onPasteCommand(of: [.fileURL, .image, .png, .tiff]) { _ in SourceButtons.paste() }
            .task { await scripted() }
    }

    /// For the screenshot tool (tools/screenshots.sh): KETAB_OCR_OPEN opens a file; for a PDF KETAB_OCR_PAGE picks one
    /// page, KETAB_OCR_BOOK=title reads the whole book. KETAB_OCR_STEP says how far to go: read, check or export (which
    /// also makes a book's files); KETAB_OCR_SETTINGS=1 shows the settings.
    private func scripted() async {
        let env = ProcessInfo.processInfo.environment
        func wait(_ done: () -> Bool) async { while !done() { try? await Task.sleep(for: .milliseconds(200)) } }
        let work = Workspace.shared
        if env["KETAB_OCR_SETTINGS"] != nil { return work.settings() }
        guard let path = env["KETAB_OCR_OPEN"] else { return }
        work.open(URL(fileURLWithPath: path))
        let step: Step = switch env["KETAB_OCR_STEP"] { case "check": .check; case "export": .export; default: .read }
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
        }
    }
}

/// The first screen's buttons.
struct SourceButtons: View {
    var body: some View {
        HStack(spacing: 10) {
            Button(S.t("choose_image")) { Self.pick(.image) }.buttonStyle(MainButton())
            Button(S.t("open_pdf")) { Self.pick(.pdf) }.buttonStyle(MainButton())
            Button(S.t("paste")) { Self.paste() }.buttonStyle(SideButton())
            Text(S.t("drop_hint")).font(.callout).foregroundStyle(Palette.muted)
        }
    }

    private static func pick(_ type: UTType) {
        let panel = NSOpenPanel()
        panel.allowedContentTypes = [type]
        if panel.runModal() == .OK, let url = panel.url { Workspace.shared.open(url) }
    }

    static func paste() {
        let board = NSPasteboard.general
        if let url = (board.readObjects(forClasses: [NSURL.self], options: [.urlReadingFileURLsOnly: true]) as? [URL])?.first {
            Workspace.shared.open(url)
        } else if let tiff = NSImage(pasteboard: board)?.tiffRepresentation {
            Workspace.shared.open(tiff, title: S.t("screenshot"))
        }
    }
}
