// Shared by the macOS and iOS apps: the Check step, the same for an image and a book.
import KetabCore
import SwiftUI

/// One unsure line after another: its print above, the text below, right or corrected. Any other line of the page can be
/// picked on the page.
struct CheckView<Item: Checkable>: View {
    let item: Item
    let wide: Bool
    let toExport: () -> Void

    @ViewState private var page: Int?
    @ViewState private var line: Int?  // the line looked at (its number on the page)
    @ViewState private var lines: [(id: Int, line: LineBox)] = []
    @ViewState private var image: CGImage?
    @ViewState private var text = ""
    @ViewState private var answered = 0
    @FocusState private var editing: Bool

    private var current: LineBox? { lines.first { $0.id == line }?.line }

    var body: some View {
        Group {
            if wide {
                HStack(spacing: 0) {
                    if item.checkPages.count > 1 { strip.frame(width: 84) }
                    canvas
                    ScrollView { pane.padding(20) }.frame(width: 380).background(Palette.background)
                }
            } else {
                VStack(spacing: 0) {
                    if item.checkPages.count > 1 && !editing { strip.frame(height: 52) }
                    canvas
                    pane.padding(16).background(Palette.background)
                }
            }
        }
        .onAppear { if page == nil { next() } }
        .task(id: page) {
            image = nil
            guard let page else { return }
            let shown = await item.pageImage(page)
            if !Task.isCancelled { image = shown }
        }
    }

    private var canvas: some View {
        PageCanvas(image: image, lines: lines, current: line, pick: { show($0) })
    }

    /// The pages read so far: yellow while they have lines to check.
    private var strip: some View {
        ScrollViewReader { scroll in
            ScrollView(wide ? .vertical : .horizontal) {
                let layout = wide ? AnyLayout(VStackLayout(spacing: 8)) : AnyLayout(HStackLayout(spacing: 8))
                layout {
                    ForEach(item.checkPages, id: \.self) { p in
                        Button { open(p) } label: { PageTile(number: p + 1, state: item.left(p) > 0 ? .check : .read, current: p == page) }
                            .buttonStyle(.plain).id(p)
                    }
                }
                .padding(8)
            }
            .onChange(of: page) { _, p in if let p { scroll.scrollTo(p) } }
        }
        .background(Palette.card)
    }

    @ViewBuilder private var pane: some View {
        if let current {
            VStack(alignment: .leading, spacing: 12) {
                HStack {
                    Text(S.t("check_title")).font(.headline)
                    Spacer()
                    if current.unsure { Text(S.t("check_count", answered + 1, answered + item.left)).foregroundStyle(Palette.muted).monospacedDigit() }
                }
                print(of: current)
                TextField("", text: $text, axis: .vertical)
                    .textFieldStyle(.plain).font(.system(size: 19)).focused($editing).lineLimit(1...3)
                    .padding(10).background(Palette.card, in: RoundedRectangle(cornerRadius: 9))
                    .overlay(RoundedRectangle(cornerRadius: 9).stroke(editing ? Palette.accent : Palette.line, lineWidth: editing ? 2 : 1))
                    .reading(current.text)
                    .onSubmit(accept)
                    .onChange(of: text) { _, t in if t.contains("\n") { text = t.replacingOccurrences(of: "\n", with: ""); accept() } }
                HStack(spacing: 10) {
                    Button(S.t(text == current.text ? "check_right" : "check_save"), action: accept)
                        .buttonStyle(MainButton()).keyboardShortcut(.defaultAction)
                    if !editing { Button(S.t("check_fix")) { editing = true }.buttonStyle(SideButton()).keyboardShortcut(.tab, modifiers: []) }
                    Spacer()
                    step(-1)
                    step(1)
                }
                #if os(macOS)
                Text(S.t("check_keys")).font(.callout).foregroundStyle(Palette.muted)
                #endif
                Button(S.t("check_skip"), action: toExport).buttonStyle(LinkButton())
            }
        } else {
            VStack(alignment: .leading, spacing: 12) {
                let waiting = (item as? Conversion).map { $0.state != .read } ?? false
                Text(S.t(answered > 0 || waiting ? "check_done" : "check_none")).font(.headline)
                if waiting || answered == 0 {
                    Text(S.t(waiting ? "check_waiting" : "check_none_text")).foregroundStyle(Palette.muted).fixedSize(horizontal: false, vertical: true)
                }
                if item.left > 0 { Button(S.t("check_next")) { next() }.buttonStyle(MainButton()) }
                else { Button(S.t("to_export"), action: toExport).buttonStyle(MainButton()).keyboardShortcut(.defaultAction) }
            }
            .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    /// The line as it is printed.
    @ViewBuilder private func print(of line: LineBox) -> some View {
        let pad = line.box.height * 0.25
        if let crop = image?.cropping(to: line.box.insetBy(dx: -pad, dy: -pad)) {
            Image(decorative: crop, scale: 1).resizable().interpolation(.high).aspectRatio(contentMode: .fit)
                .frame(maxWidth: .infinity, maxHeight: 90)
                .padding(8).background(.white, in: RoundedRectangle(cornerRadius: 9))
                .overlay(RoundedRectangle(cornerRadius: 9).stroke(Palette.checkInk, lineWidth: line.unsure ? 1.5 : 0))
        }
    }

    private func step(_ by: Int) -> some View {
        Button { move(by) } label: { Image(systemName: by < 0 ? "chevron.backward" : "chevron.forward").frame(width: 26, height: 28) }
            .buttonStyle(LinkButton()).help(S.t(by < 0 ? "check_previous" : "check_next")).accessibilityLabel(S.t(by < 0 ? "check_previous" : "check_next"))
    }

    // MARK: moving

    private func open(_ p: Int) {
        load(p)
        show(lines.first { $0.line.unsure }?.id)
    }

    private func load(_ p: Int) {
        page = p
        lines = item.checkLines(p)
    }

    private func show(_ id: Int?) {
        line = id
        text = current?.text ?? ""
    }

    /// The next unsure line after this one, on this page or a later one, then from the start.
    private func next() {
        let pages = item.checkPages
        guard !pages.isEmpty else { return }
        if let page, let k = lines.firstIndex(where: { $0.id == line }), let n = lines[(k + 1)...].first(where: { $0.line.unsure }) {
            self.page = page
            return show(n.id)
        }
        let start = page.flatMap { pages.firstIndex(of: $0) } ?? -1
        for k in 1...pages.count {
            let p = pages[(start + k) % pages.count]
            if item.left(p) > 0 { return open(p) }
        }
        if page == nil { load(pages[0]) }  // nothing to check: the page is there to pick a line
        show(nil)
    }

    /// To the unsure line before or after, without an answer.
    private func move(_ by: Int) {
        if by > 0 { return next() }
        let k = lines.firstIndex { $0.id == line } ?? lines.count
        if let p = lines[..<k].last(where: { $0.line.unsure }) { return show(p.id) }
        let pages = item.checkPages
        guard let page, let at = pages.firstIndex(of: page), let p = pages[..<at].last(where: { item.left($0) > 0 }) else { return }
        load(p)
        show(lines.last { $0.line.unsure }?.id)
    }

    private func accept() {
        guard let page, let line, let current else { return }
        let correction = text.trimmingCharacters(in: .whitespaces)
        if correction.isEmpty { return }
        let wasUnsure = current.unsure
        item.correct(page, line, correction)
        lines = item.checkLines(page)
        if wasUnsure { answered += 1 }
        next()
        if self.line == nil { editing = false }
    }
}

/// A page of a book as a numbered tile.
struct PageTile: View {
    enum State { case waiting, reading, read, check }
    let number: Int
    let state: State
    var current = false

    var body: some View {
        Text(S.t("{0}", number)).font(.callout.monospacedDigit()).frame(minWidth: 44, minHeight: 34)
            .foregroundStyle(state == .check ? Color(red: 0.07, green: 0.09, blue: 0.16) : state == .waiting ? Palette.muted : Palette.accent)
            .background(state == .check ? Palette.checkFill : state == .waiting ? Palette.card : Palette.soft, in: RoundedRectangle(cornerRadius: 6))
            .overlay(RoundedRectangle(cornerRadius: 6).stroke(current || state == .reading ? Palette.accent : state == .check ? Palette.checkInk : Palette.line,
                                                              lineWidth: current || state == .reading ? 2 : 1))
            .contentShape(Rectangle())
    }
}
