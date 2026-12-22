// Shared by the macOS and iOS apps.
import SwiftUI

/// A page, fitted into the view, with its lines: the unsure ones in yellow, the one being looked at outlined.
struct PageCanvas: View {
    let image: CGImage?
    var lines: [(id: Int, line: LineBox)] = []
    var current: Int?
    /// Set to let the user drag over an area (image pixels).
    var selection: Binding<CGRect?>?
    /// A line was clicked or tapped.
    var pick: ((Int) -> Void)?

    var body: some View {
        GeometryReader { geo in
            ZStack(alignment: .topLeading) {
                Palette.desk
                if let image {
                    let fit = Self.fit(CGSize(width: image.width, height: image.height), in: geo.size)
                    Image(decorative: image, scale: 1).resizable().interpolation(.high)
                        .frame(width: fit.width, height: fit.height).offset(x: fit.minX, y: fit.minY)
                    let marked = lines.filter { $0.line.unsure || $0.id == current }
                        .map { (id: $0.id, box: view($0.line.box, fit, image).insetBy(dx: -2, dy: -1)) }
                    Canvas { ctx, _ in
                        for m in marked { ctx.fill(Path(m.box), with: .color(Palette.checkFill)) }
                    }
                    .blendMode(.multiply)  // the print stays readable under the colour
                    .allowsHitTesting(false)
                    Canvas { ctx, size in
                        for (id, r) in marked {
                            ctx.stroke(Path(roundedRect: r, cornerRadius: 2), with: .color(Palette.checkInk), lineWidth: id == current ? 2.5 : 1)
                        }
                        if let s = selection?.wrappedValue {
                            let r = view(s, fit, image)
                            var outside = Path(CGRect(origin: .zero, size: size))
                            outside.addRect(r)
                            ctx.fill(outside, with: .color(.black.opacity(0.4)), style: FillStyle(eoFill: true))
                            ctx.stroke(Path(r), with: .color(Color(red: 0.14, green: 0.27, blue: 0.69)), lineWidth: 2)
                        }
                    }
                    .allowsHitTesting(false)
                    Color.clear.contentShape(Rectangle()).gesture(drag(fit, image))
                } else {
                    ProgressView().frame(width: geo.size.width, height: geo.size.height)
                }
            }
        }
        .clipped()
        .environment(\.layoutDirection, .leftToRight)  // the page is a picture: never mirrored
    }

    private func drag(_ fit: CGRect, _ image: CGImage) -> some Gesture {
        DragGesture(minimumDistance: 0).onChanged { g in
            guard let selection, hypot(g.translation.width, g.translation.height) >= 6 else { return }
            let a = pixel(g.startLocation, fit, image), b = pixel(g.location, fit, image)
            selection.wrappedValue = CGRect(x: min(a.x, b.x), y: min(a.y, b.y), width: abs(a.x - b.x), height: abs(a.y - b.y))
        }.onEnded { g in
            if hypot(g.translation.width, g.translation.height) >= 6 { return }
            let p = pixel(g.location, fit, image)
            if let pick, let hit = lines.first(where: { $0.line.box.insetBy(dx: -4, dy: -4).contains(p) }) {
                pick(hit.id)
            } else {
                selection?.wrappedValue = nil
            }
        }
    }

    static func fit(_ size: CGSize, in area: CGSize) -> CGRect {
        let area = CGRect(origin: .zero, size: area).insetBy(dx: 12, dy: 12)
        let scale = max(0.001, min(area.width / size.width, area.height / size.height))
        let w = size.width * scale, h = size.height * scale
        return CGRect(x: area.midX - w / 2, y: area.midY - h / 2, width: w, height: h)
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
