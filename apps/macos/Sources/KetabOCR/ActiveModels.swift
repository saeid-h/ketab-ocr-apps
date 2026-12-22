// Shared by the macOS and iOS apps (the iOS project compiles this file from here): the models the app reads with and
// Help's model updates (docs/models.md, ADR 0011).
import Foundation
import KetabCore
import Observation
import SwiftUI

/// The models the app reads with: the ones it came with, or a model update's.
final class ActiveModels: @unchecked Sendable {
    static let shared = ActiveModels()
    let updates: ModelUpdates

    private init() {
        #if os(iOS)
        let platform = "ios"
        #else
        let platform = "macos"
        #endif
        let lock = (try? Data(contentsOf: Storage.lockFile)) ?? Data()
        let pack = Storage.data.appendingPathComponent("book-models")  // as ModelPack keeps it
        updates = ModelUpdates(
            dir: Storage.data.appendingPathComponent("models"), builtIn: try! ModelSet.fromLock(lock),
            builtInURL: { name in
                name.hasPrefix("book/") && name != ModelSet.lines ? pack.appendingPathComponent(name) : Storage.bundled(name)
            },
            platform: platform, appVersion: Storage.appVersion)
        updates.checkCrashes(lastRunCrashed: CrashLog.lastRunCrashed)
    }

    /// The reader with its line finder. An update that does not load is given up for the built-in models.
    func reader() throws -> KetabOcr {
        func load() throws -> KetabOcr {
            try KetabOcr(reader: Data(contentsOf: updates.url(updates.active.readerFile)), lines: Data(contentsOf: updates.url(ModelSet.lines)))
        }
        do {
            return try load()
        } catch where updates.updated {
            updates.useBuiltIn(reason: "the updated reader did not load: \(error.localizedDescription)")
            CrashLog.record("Back to the built-in models", "\(error)")
            return try load()
        }
    }
}

/// Help's model updates: the check, the offer, the progress and the answer, shared by Help and the weekly check.
@MainActor @Observable final class ModelUpdateUI {
    static let shared = ModelUpdateUI()

    enum Prompt: Identifiable {
        case offer(ModelCheck, ModelSet, Int64)
        case installing(done: Int64, total: Int64)  // total < 0: testing
        case done(ModelSet)
        case failed(String)

        var id: String { "model-update" }  // one sheet for every step: its content changes in place
    }

    /// The answer to a check from Help (a string key), or nil.
    var status: String?
    var prompt: Prompt?
    /// Changes when the active set changes: views showing it are drawn again.
    var generation = 0
    var checking = false
    private let cancelled = Flag()

    var weekly: Bool {
        get { access(keyPath: \.weekly); return UserDefaults.standard.bool(forKey: "models_weekly") }
        set { withMutation(keyPath: \.weekly) { UserDefaults.standard.set(newValue, forKey: "models_weekly") } }
    }

    private var updates: ModelUpdates { ActiveModels.shared.updates }

    /// At start, if the user turned the weekly check on and a week has passed.
    func weeklyCheck() {
        let last = UserDefaults.standard.double(forKey: "models_checked")
        if weekly && Date().timeIntervalSince1970 - last > 7 * 24 * 3600 { check(fromHelp: false) }
    }

    /// Asked from Help (the answer is shown there) or by the weekly check (only an offer is shown).
    func check(fromHelp: Bool) {
        guard !checking else { return }
        checking = true
        if fromHelp { status = "models_checking" }
        let book = ModelPack.shared.state == .ready
        let updates = updates
        Task.detached {
            let result = Result { try updates.check(bookInstalled: book) }
            await MainActor.run {
                self.checking = false
                UserDefaults.standard.set(Date().timeIntervalSince1970, forKey: "models_checked")
                switch result {
                case .success(let check):
                    if case let .offer(set, _, size, _) = check {
                        self.status = nil
                        self.prompt = .offer(check, set, size)
                        return
                    }
                    guard fromHelp else { return }
                    self.status = switch check {
                    case .current: "models_current"
                    case .appTooOld: "models_app"
                    default: "models_untestable"
                    }
                case .failure:
                    if fromHelp { self.status = "models_no_network" }
                }
            }
        }
    }

    func install(_ check: ModelCheck, size: Int64) {
        cancelled.value = false
        let cancelled = cancelled
        prompt = .installing(done: 0, total: size)
        CrashLog.note("installing a model update")
        let updates = updates
        Task.detached {
            let result = Result {
                try updates.install(check, progress: { done, total in
                    Task { @MainActor in if case .installing = self.prompt { self.prompt = .installing(done: done, total: total) } }
                }, cancelled: { cancelled.value })
            }
            await MainActor.run {
                CrashLog.note("idle")
                switch result {
                case .success:
                    Reader.shared.reset()
                    Conversions.shared.unload()
                    self.generation += 1
                    self.prompt = .done(updates.active)
                case .failure(let error):
                    if cancelled.value { self.prompt = nil; return }
                    let message = switch error {
                    case ModelUpdateError.selfTestFailed(let cer): S.t("models_selftest_failed", 100 * cer)
                    case is URLError: S.t("models_no_network")
                    default: error.localizedDescription
                    }
                    self.prompt = .failed(message)
                }
            }
        }
    }

    func cancel() {
        cancelled.value = true
        prompt = nil
    }

    func useBuiltIn() {
        updates.useBuiltIn()
        Reader.shared.reset()
        Conversions.shared.unload()
        generation += 1
    }
}

/// Help's "Model updates" rows: which models the app reads with, the check, the weekly setting, the way back.
struct ModelUpdatesRows: View {
    private var ui: ModelUpdateUI { .shared }

    var body: some View {
        let _ = ui.generation
        let updates = ActiveModels.shared.updates
        let set = updates.active
        Text(S.t(updates.updated ? "models_updated" : "models_builtin", set.reader, set.tag)).fixedSize(horizontal: false, vertical: true)
        if !updates.fellBack.isEmpty { Text(S.t("models_back", updates.fellBack)).fixedSize(horizontal: false, vertical: true) }
        Text(S.t("models_privacy")).font(.callout).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true)
        Button(S.t("models_check")) { ui.check(fromHelp: true) }.buttonStyle(SideButton()).disabled(ui.checking)
        if let status = ui.status { Text(S.t(status)).fixedSize(horizontal: false, vertical: true) }
        Toggle(S.t("models_weekly"), isOn: Binding(get: { ui.weekly }, set: { ui.weekly = $0 }))
        if updates.updated { Button(S.t("models_builtin_button")) { ui.useBuiltIn() }.buttonStyle(SideButton()) }
    }
}

/// The model update's dialogs, over the whole window: the offer, the progress, the result.
struct ModelUpdateDialogs: ViewModifier {
    private var ui: ModelUpdateUI { .shared }

    func body(content: Content) -> some View {
        content.sheet(item: Binding(get: { ui.prompt }, set: { ui.prompt = $0 })) { prompt in
            VStack(alignment: .leading, spacing: 16) {
                Text(S.t("models_title")).font(.headline)
                switch prompt {
                case let .offer(check, set, size):
                    Text(S.t("models_offer", set.reader, set.tag, max(1, Int((Double(size) / 1e6).rounded())))).fixedSize(horizontal: false, vertical: true)
                    HStack {
                        Spacer()
                        Button(S.t("cancel")) { ui.prompt = nil }.keyboardShortcut(.cancelAction)
                        Button(S.t("book_models_download")) { ui.install(check, size: size) }.keyboardShortcut(.defaultAction)
                    }
                case let .installing(done, total):
                    if total < 0 {
                        Text(S.t("models_testing"))
                        ProgressView().frame(maxWidth: .infinity)
                    } else {
                        Text(S.t("models_downloading", Int((Double(done) / 1e6).rounded()), max(1, Int((Double(total) / 1e6).rounded()))))
                        ProgressView(value: total > 0 ? Double(done) / Double(total) : 0)
                    }
                    HStack {
                        Spacer()
                        Button(S.t("cancel")) { ui.cancel() }.keyboardShortcut(.cancelAction)
                    }
                case .done(let set):
                    Text(S.t("models_done", set.reader, set.tag)).fixedSize(horizontal: false, vertical: true)
                    HStack {
                        Spacer()
                        Button(S.t("ok")) { ui.prompt = nil }.keyboardShortcut(.defaultAction)
                    }
                case .failed(let message):
                    Text(S.t("models_failed", message)).fixedSize(horizontal: false, vertical: true)
                    HStack {
                        Spacer()
                        Button(S.t("ok")) { ui.prompt = nil }.keyboardShortcut(.defaultAction)
                    }
                }
            }
            .padding(24)
            .frame(minWidth: 320, idealWidth: 440)
            .interactiveDismissDisabled()
            .environment(\.layoutDirection, S.fa ? .rightToLeft : .leftToRight)
        }
    }
}

/// A flag set on one thread and read on another.
final class Flag: @unchecked Sendable {
    private let lock = NSLock()
    private var _value = false
    var value: Bool {
        get { lock.withLock { _value } }
        set { lock.withLock { _value = newValue } }
    }
}
