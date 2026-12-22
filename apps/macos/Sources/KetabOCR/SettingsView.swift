// Shared by the macOS and iOS apps: settings, help, credits and licences on one page, and the app's own updates.
import KetabCore
import Observation
import SwiftUI

/// The app's own updates (ADR 0013): looked for when the user asks, or weekly if they turned that on.
@MainActor @Observable final class AppUpdateUI {
    static let shared = AppUpdateUI()
    var offer: AppUpdate?
    /// The answer to a check from Settings (a string key), or nil.
    var status: String?
    var checking = false

    var weekly: Bool {
        get { access(keyPath: \.weekly); return UserDefaults.standard.bool(forKey: "app_weekly") }
        set { withMutation(keyPath: \.weekly) { UserDefaults.standard.set(newValue, forKey: "app_weekly") } }
    }

    /// At start, if the user turned the weekly check on and a week has passed.
    func weeklyCheck() {
        let last = UserDefaults.standard.double(forKey: "app_checked")
        if weekly && Date().timeIntervalSince1970 - last > 7 * 24 * 3600 { check(asked: false) }
    }

    func check(asked: Bool) {
        guard !checking else { return }
        checking = true
        if asked { status = "app_checking" }
        Task.detached {
            let result = Result { try AppUpdates(platform: Storage.platform.name, kind: Storage.platform.kind, appVersion: Storage.appVersion).check() }
            await MainActor.run {
                self.checking = false
                switch result {
                case .success(let offer):
                    UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: "app_checked")
                    self.offer = offer
                    self.status = asked && offer == nil ? "app_current" : nil
                case .failure:
                    self.status = asked ? "app_no_network" : nil
                }
            }
        }
    }
}

/// The new version, on the first screen and in Settings, until the user takes it or says later.
struct AppUpdateOffer: View {
    private var ui: AppUpdateUI { .shared }
    @Environment(\.openURL) private var openURL

    var body: some View {
        if let offer = ui.offer {
            VStack(alignment: .leading, spacing: 10) {
                Text(S.t("app_offer", offer.version, S.mb(offer.size))).fontWeight(.semibold)
                if let news = offer.news[S.fa ? "fa" : "en"] { Text(news).fixedSize(horizontal: false, vertical: true) }
                Text(S.t("app_offer_note")).font(.callout).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true)
                HStack(spacing: 10) {
                    Button(S.t("app_get")) {
                        #if os(iOS)
                        openURL(offer.page)
                        #else
                        openURL(offer.url)
                        #endif
                    }.buttonStyle(MainButton())
                    Button(S.t("app_later")) { ui.offer = nil }.buttonStyle(SideButton())
                }
            }
            .card()
        }
    }
}

struct SettingsView: View {
    private var language: Language { .shared }
    private var app: AppUpdateUI { .shared }
    @ViewState private var showHelp = false
    @ViewState private var showAbout = false

    var body: some View {
        ScrollView {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 14) {
                    choice("language_title", Binding(get: { language.fa ? "fa" : "en" }, set: { language.fa = $0 == "fa" }),
                           [("en", "English"), ("fa", "فارسی")])
                    choice("theme", Binding(get: { language.theme }, set: { language.theme = $0 }),
                           [("system", S.t("theme_system")), ("light", S.t("theme_light")), ("dark", S.t("theme_dark"))])
                }
                .card()
                section("app_updates") {
                    Text(S.t("app_version", Storage.appVersion))
                    Button(S.t("app_check")) { app.check(asked: true) }.buttonStyle(SideButton()).disabled(app.checking)
                    if let status = app.status { para(status) }
                    Toggle(S.t("app_weekly"), isOn: Binding(get: { app.weekly }, set: { app.weekly = $0 }))
                    note("app_privacy")
                }
                AppUpdateOffer()
                section("models_title") { ModelUpdatesRows() }
                section("book_models") { BookModelsRows() }
                VStack(alignment: .leading, spacing: 8) {
                    Toggle(S.t("keep_documents"), isOn: Binding(get: { Documents.shared.keep }, set: { Documents.shared.keep = $0 }))
                    note("keep_documents_text")
                }
                .card()
                fold("help", $showHelp) { help }
                fold("about", $showAbout) { about }
                section("about_privacy_title") { para("about_privacy") }
            }
            .padding(20)
            .frame(maxWidth: 760, alignment: .leading)
            .frame(maxWidth: .infinity)
        }
    }

    @ViewBuilder private var help: some View {
        ForEach(["help_1", "help_2", "help_3", "help_4", "help_5"], id: \.self) { para($0) }
        Text(S.t("help_tips_title")).fontWeight(.semibold).padding(.top, 4)
        ForEach(["help_tip_1", "help_tip_2", "help_tip_3"], id: \.self) { para($0) }
        Text(S.t("help_limits_title")).fontWeight(.semibold).padding(.top, 4)
        para("help_limits")
        Link(S.t("full_manual"), destination: MainView.manual(fa: S.fa)).foregroundStyle(Palette.accent)
        Text(S.t("crash_title")).fontWeight(.semibold).padding(.top, 4)
        let report = CrashLog.read()
        para(report == nil ? "crash_none" : "crash_some")
        if let report {
            HStack(spacing: 10) {
                Button(S.t("crash_copy")) { Clipboard.copy(report) }.buttonStyle(SideButton())
                #if os(macOS)
                Button(S.t("crash_folder")) { NSWorkspace.shared.activateFileViewerSelecting([CrashLog.file]) }.buttonStyle(SideButton())
                #endif
            }
        }
    }

    @ViewBuilder private var about: some View {
        Text(S.t("about_credit_title")).fontWeight(.semibold)
        para("about_credit")
        note("about_links")
        para("about_app")
        let _ = ModelUpdateUI.shared.generation
        let set = ActiveModels.shared.updates.active
        Text(S.t("about_versions", Storage.appVersion, set.reader, ModelPack.shared.upstreamTag, "\(set.tag) \(set.revision.prefix(10))"))
            .font(.callout).foregroundStyle(Palette.muted)
        Text(S.t("about_licenses_title")).fontWeight(.semibold).padding(.top, 4)
        note("about_licenses")
    }

    private func choice(_ title: String, _ value: Binding<String>, _ options: [(String, String)]) -> some View {
        HStack {
            Text(S.t(title))
            Spacer()
            Picker(S.t(title), selection: value) { ForEach(options, id: \.0) { Text($0.1).tag($0.0) } }
                .pickerStyle(.segmented).labelsHidden().fixedSize()
        }
    }

    private func section<V: View>(_ title: String, @ViewBuilder _ content: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Text(S.t(title)).font(.headline)
            content()
        }
        .card()
    }

    private func fold<V: View>(_ title: String, _ open: Binding<Bool>, @ViewBuilder _ content: () -> V) -> some View {
        VStack(alignment: .leading, spacing: 10) {
            Button { open.wrappedValue.toggle() } label: {
                HStack {
                    Text(S.t(title)).font(.headline)
                    Spacer()
                    Image(systemName: open.wrappedValue ? "chevron.up" : "chevron.down").foregroundStyle(Palette.accent)
                }
                .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if open.wrappedValue { content() }
        }
        .card()
    }

    private func para(_ key: String) -> some View {
        Text(S.t(key)).fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
    }

    private func note(_ key: String) -> some View {
        Text(S.t(key)).font(.callout).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true).textSelection(.enabled)
    }
}
