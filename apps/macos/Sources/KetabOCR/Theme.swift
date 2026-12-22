// Shared by the macOS and iOS apps: the look of "Proofread" (docs/decisions/0012-proofread-design.md).
import SwiftUI

#if os(macOS)
import AppKit
typealias PlatformColor = NSColor
#else
import UIKit
typealias PlatformColor = UIColor
#endif

/// The colours, light and dark. Yellow only ever means "check this".
enum Palette {
    static let background = color(0xF5F6F8, 0x10131B)
    static let card = color(0xFFFFFF, 0x191E2A)
    static let line = color(0xD9DDE5, 0x323A4C)
    static let desk = color(0xDFE3EA, 0x090B10)  // behind the page
    static let text = color(0x13182A, 0xE8EBF5)
    static let muted = color(0x59607A, 0xA5ADC3)
    static let accent = color(0x2346B0, 0x9DB4FF)
    static let soft = color(0xE2E8FA, 0x252F50)
    static let onAccent = color(0xFFFFFF, 0x0C1536)
    static let check = color(0xC27A00, 0xF0B04D)
    static let checkFill = Color(red: 1, green: 0xE2 / 255, blue: 0xA8 / 255)  // on the page, which is always paper
    static let checkInk = Color(red: 0xC2 / 255, green: 0x7A / 255, blue: 0)

    private static func color(_ light: UInt32, _ dark: UInt32) -> Color {
        func rgb(_ v: UInt32) -> PlatformColor {
            PlatformColor(red: CGFloat(v >> 16 & 255) / 255, green: CGFloat(v >> 8 & 255) / 255, blue: CGFloat(v & 255) / 255, alpha: 1)
        }
        #if os(macOS)
        return Color(nsColor: NSColor(name: nil) { $0.bestMatch(from: [.aqua, .darkAqua]) == .darkAqua ? rgb(dark) : rgb(light) })
        #else
        return Color(uiColor: UIColor { $0.userInterfaceStyle == .dark ? rgb(dark) : rgb(light) })
        #endif
    }
}

struct MainButton: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.fontWeight(.semibold).lineLimit(1)
            .padding(.horizontal, 16).padding(.vertical, 9)
            .foregroundStyle(Palette.onAccent)
            .background(Palette.accent, in: RoundedRectangle(cornerRadius: 9))
            .opacity(enabled ? configuration.isPressed ? 0.75 : 1 : 0.4)
            .contentShape(Rectangle())
    }
}

struct SideButton: ButtonStyle {
    @Environment(\.isEnabled) private var enabled
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.lineLimit(1)
            .padding(.horizontal, 14).padding(.vertical, 8)
            .foregroundStyle(Palette.text)
            .background(Palette.card, in: RoundedRectangle(cornerRadius: 9))
            .overlay(RoundedRectangle(cornerRadius: 9).stroke(Palette.line))
            .opacity(enabled ? configuration.isPressed ? 0.6 : 1 : 0.4)
            .contentShape(Rectangle())
    }
}

/// A plain text button in the accent colour.
struct LinkButton: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label.foregroundStyle(Palette.accent).opacity(configuration.isPressed ? 0.6 : 1).contentShape(Rectangle())
    }
}

extension View {
    func card() -> some View {
        padding(14).frame(maxWidth: .infinity, alignment: .leading)
            .background(Palette.card, in: RoundedRectangle(cornerRadius: 9))
            .overlay(RoundedRectangle(cornerRadius: 9).stroke(Palette.line))
    }

    /// Persian text in its own direction, whatever the interface's.
    func reading(_ text: String) -> some View {
        environment(\.layoutDirection, isPersian(text) ? .rightToLeft : .leftToRight)
    }

    /// The same for a text field: macOS puts a right-to-left field's text on the left, whatever its alignment.
    func typing(_ text: String) -> some View {
        #if os(macOS)
        multilineTextAlignment(isPersian(text) ? .trailing : .leading).environment(\.layoutDirection, .leftToRight)
        #else
        reading(text)
        #endif
    }

    private func isPersian(_ text: String) -> Bool { text.unicodeScalars.contains { (0x0590...0x08FF).contains($0.value) } }
}

/// The four steps, the same for a photo and a whole book.
enum Step: Int, CaseIterable { case open, read, check, export
    @MainActor var title: String { S.t(["step_open", "step_read", "step_check", "step_export"][rawValue]) }
}

struct StepBar: View {
    let current: Step
    let available: (Step) -> Bool
    let go: (Step) -> Void

    var body: some View {
        HStack(spacing: 6) {
            ForEach(Step.allCases, id: \.self) { step in
                let here = step == current
                Button { go(step) } label: {
                    HStack(spacing: 6) {
                        Text(S.t("{0}", step.rawValue + 1)).font(.caption.bold()).frame(width: 20, height: 20)
                            .foregroundStyle(here ? Palette.onAccent : step.rawValue < current.rawValue ? Palette.accent : Palette.muted)
                            .background(here ? Palette.accent : step.rawValue < current.rawValue ? Palette.soft : .clear, in: Circle())
                            .overlay(Circle().stroke(here ? .clear : Palette.line))
                        Text(step.title).fontWeight(here ? .semibold : .regular).lineLimit(1).fixedSize()
                            .foregroundStyle(here ? Palette.text : Palette.muted)
                    }
                    .font(.callout)
                    .contentShape(Rectangle())
                }
                .buttonStyle(.plain)
                .disabled(!here && !available(step))
                .allowsHitTesting(!here)
                .accessibilityAddTraits(here ? .isSelected : [])
                if step != .export { Rectangle().fill(Palette.line).frame(height: 1).frame(minWidth: 4, maxWidth: 36) }
            }
        }
    }
}
