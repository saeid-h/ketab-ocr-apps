import KetabCore
import SwiftUI

@main
struct KetabApp: App {
    @Environment(\.scenePhase) private var phase

    init() {
        OnnxSession.lowMemory = true  // phones: keep each model's memory near its weights
        CrashLog.start()
        _ = ActiveModels.shared  // gives up an update the app crashed with twice
        ModelUpdateUI.shared.weeklyCheck()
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
    enum Tab: Hashable { case read, books, about }

    @State private var tab = Tab.read
    @State private var read = ReadModel()
    private var language: Language { .shared }

    static func manual(fa: Bool) -> URL {
        URL(string: "https://github.com/saeid-h/ketab-ocr-apps/blob/main/docs/manuals/ios/\(fa ? "fa" : "en").md")!
    }

    var body: some View {
        TabView(selection: $tab) {
            ReadView(model: read).tabItem { Label(S.t("tab_read"), systemImage: "text.viewfinder") }.tag(Tab.read)
            BooksView().tabItem { Label(S.t("tab_books"), systemImage: "books.vertical") }.tag(Tab.books)
            AboutView().tabItem { Label(S.t("tab_about"), systemImage: "info.circle") }.tag(Tab.about)
        }
        .modifier(ModelUpdateDialogs())
        .environment(\.layoutDirection, language.fa ? .rightToLeft : .leftToRight)
        .environment(\.locale, Locale(identifier: language.fa ? "fa" : "en"))
        .onOpenURL { url in  // an image or a PDF opened with the app from Files or another app
            if let copy = try? Storage.copyIn(url) {
                read.open(copy)
                tab = .read
            }
        }
        // a book conversion stops when the phone locks: keep the screen on while one runs
        .onChange(of: Conversions.shared.isBusy, initial: true) { _, busy in UIApplication.shared.isIdleTimerDisabled = busy }
        .onAppear { if let tab = ProcessInfo.processInfo.environment["KETAB_OCR_TAB"] { self.tab = tab == "books" ? .books : tab == "about" ? .about : .read } }
        .task { await scripted() }
    }

    /// For the screenshot tool (tools/screenshots.sh, on the Simulator): KETAB_OCR_OPEN opens a file, KETAB_OCR_PAGE
    /// picks the PDF page, KETAB_OCR_READ=page reads it; KETAB_OCR_CONVERT converts a whole PDF book.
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

/// Language, help, credits, privacy and licences.
struct AboutView: View {
    private var language: Language { .shared }

    var body: some View {
        NavigationStack {
            List {
                Section(S.t("language_title")) {
                    Picker(S.t("language_title"), selection: Binding(get: { language.fa }, set: { language.fa = $0 })) {
                        Text("فارسی").tag(true)
                        Text("English").tag(false)
                    }
                    .pickerStyle(.segmented)
                }
                Section(S.t("help_title")) {
                    ForEach(["help_1", "help_2", "help_3", "help_4"], id: \.self) { para($0) }
                    Link(S.t("full_manual"), destination: MainView.manual(fa: S.fa))
                }
                Section(S.t("help_tips_title")) {
                    ForEach(["help_tip_1", "help_tip_2", "help_tip_3"], id: \.self) { para($0) }
                }
                Section(S.t("help_limits_title")) { para("help_limits") }
                Section(S.t("crash_title")) {
                    let report = CrashLog.read()
                    para(report == nil ? "crash_none" : "crash_some")
                    if let report {
                        Button(S.t("crash_copy")) { UIPasteboard.general.string = report }
                    }
                }
                Section(S.t("models_title")) { ModelUpdatesRows() }
                Section(S.t("about_credit_title")) {
                    para("about_credit")
                    Text(S.t("about_links")).font(.footnote).foregroundStyle(.secondary).textSelection(.enabled)
                    para("about_app")
                    let _ = ModelUpdateUI.shared.generation
                    let set = ActiveModels.shared.updates.active
                    Text(S.t("about_versions", Storage.appVersion, set.reader, ModelPack.shared.upstreamTag, "\(set.tag) \(set.revision.prefix(10))"))
                        .font(.footnote).foregroundStyle(.secondary)
                }
                Section(S.t("about_privacy_title")) { para("about_privacy") }
                Section(S.t("about_licenses_title")) {
                    Text(S.t("about_licenses")).font(.footnote).foregroundStyle(.secondary).textSelection(.enabled)
                }
            }
            .navigationTitle(S.t("tab_about"))
        }
    }

    private func para(_ key: String) -> some View {
        Text(S.t(key)).textSelection(.enabled)
    }
}
