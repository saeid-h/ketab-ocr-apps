import AppKit
import KetabCore
import SwiftUI

@main
struct KetabApp: App {
    @NSApplicationDelegateAdaptor(AppDelegate.self) private var delegate

    init() {
        CrashLog.start()
        _ = ActiveModels.shared  // gives up an update the app crashed with twice
        ModelUpdateUI.shared.weeklyCheck()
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

    func applicationWillTerminate(_ notification: Notification) { CrashLog.stop() }

    func applicationShouldTerminateAfterLastWindowClosed(_ sender: NSApplication) -> Bool { true }
}

struct MainView: View {
    enum Tab: Hashable { case read, books, about }

    @ViewState private var tab = Tab.read
    @ViewState private var read = ReadModel()
    private var language: Language { .shared }

    static func manual(fa: Bool) -> URL {
        URL(string: "https://github.com/saeid-h/ketab-ocr-apps/blob/main/docs/manuals/macos/\(fa ? "fa" : "en").md")!
    }

    var body: some View {
        TabView(selection: $tab) {
            ReadView(model: read).tabItem { Text(S.t("tab_read")) }.tag(Tab.read)
            BooksView().tabItem { Text(S.t("tab_books")) }.tag(Tab.books)
            AboutView().tabItem { Text(S.t("tab_about")) }.tag(Tab.about)
        }
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button(S.t("language")) { language.fa.toggle() }
            }
        }
        .modifier(ModelUpdateDialogs())
        .environment(\.layoutDirection, language.fa ? .rightToLeft : .leftToRight)
        .environment(\.locale, Locale(identifier: language.fa ? "fa" : "en"))
        .frame(minWidth: 860, minHeight: 560)
        .onAppear { if let tab = ProcessInfo.processInfo.environment["KETAB_OCR_TAB"] { self.tab = tab == "books" ? .books : tab == "about" ? .about : .read } }
        .task { await scripted() }
    }

    /// For the screenshot tool (tools/screenshots.sh): KETAB_OCR_OPEN opens a file, KETAB_OCR_PAGE picks the PDF
    /// page, KETAB_OCR_READ=page reads it; KETAB_OCR_CONVERT converts a whole PDF book (Word, EPUB, searchable PDF).
    private func scripted() async {
        let env = ProcessInfo.processInfo.environment
        if let path = env["KETAB_OCR_CONVERT"], let pdf = try? PdfDocument(url: URL(fileURLWithPath: path)) {
            let title = env["KETAB_OCR_TITLE"] ?? URL(fileURLWithPath: path).deletingPathExtension().lastPathComponent
            Conversions.shared.add(Conversion(id: "screenshot", pdf: URL(fileURLWithPath: path), title: title, pages: Array(0..<pdf.pageCount),
                                              formats: [.pdf, .docx, .epub], output: BooksView.folder(title)))
        }
        guard let path = env["KETAB_OCR_OPEN"] else { return }
        read.open(URL(fileURLWithPath: path))
        if let page = env["KETAB_OCR_PAGE"].flatMap(Int.init) { read.page = page }
        guard env["KETAB_OCR_READ"] == "page" else { return }
        for _ in 0..<100 where !read.canReadPage { try? await Task.sleep(for: .milliseconds(100)) }
        try? await Task.sleep(for: .milliseconds(300))  // the PDF page shown last
        read.read(selected: false)
    }
}

/// Help, credits, privacy and licences.
struct AboutView: View {
    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                Text(S.t("help_title")).font(.title2.bold())
                ForEach(["help_1", "help_2", "help_3", "help_4"], id: \.self) { para($0) }
                Text(S.t("help_tips_title")).font(.headline).padding(.top, 6)
                ForEach(["help_tip_1", "help_tip_2", "help_tip_3"], id: \.self) { para($0) }
                Text(S.t("help_limits_title")).font(.headline).padding(.top, 6)
                para("help_limits")
                Button(S.t("full_manual")) { NSWorkspace.shared.open(MainView.manual(fa: S.fa)) }
                Text(S.t("crash_title")).font(.headline).padding(.top, 6)
                let report = CrashLog.read()
                para(report == nil ? "crash_none" : "crash_some")
                if let report {
                    HStack {
                        Button(S.t("crash_copy")) {
                            NSPasteboard.general.clearContents()
                            NSPasteboard.general.setString(report, forType: .string)
                        }
                        Button(S.t("crash_folder")) { NSWorkspace.shared.activateFileViewerSelecting([CrashLog.file]) }
                    }
                }
                Text(S.t("models_title")).font(.headline).padding(.top, 6)
                ModelUpdatesRows()
                Divider().padding(.vertical, 8)
                Text(S.t("about_credit_title")).font(.title3.bold())
                para("about_credit")
                Text(S.t("about_links")).textSelection(.enabled).foregroundStyle(.secondary)
                para("about_app")
                let _ = ModelUpdateUI.shared.generation
                let set = ActiveModels.shared.updates.active
                Text(S.t("about_versions", Storage.appVersion, set.reader, ModelPack.shared.upstreamTag, "\(set.tag) \(set.revision.prefix(10))"))
                    .foregroundStyle(.secondary).font(.callout)
                Text(S.t("about_privacy_title")).font(.headline).padding(.top, 6)
                para("about_privacy")
                Text(S.t("about_licenses_title")).font(.headline).padding(.top, 6)
                Text(S.t("about_licenses")).foregroundStyle(.secondary).textSelection(.enabled)
            }
            .padding(20)
            .frame(maxWidth: 760, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }

    private func para(_ key: String) -> some View {
        Text(S.t(key)).fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
    }
}
