// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/text_lines.py (Apache-2.0, https://github.com/iw4p/ketab-ocr),
// which follows PaddleX's DBNet pre/post-processing (Apache-2.0). The polygon offset follows Clipper's ClipperOffset
// (Boost Software License 1.0, as used through pyclipper).
// Modified: ported from Python to Swift (by way of the Kotlin port in apps/android). See NOTICE in the repository root.
import Foundation

/// Text line finder: PaddleOCR's PP-OCRv5 mobile detector (DBNet, `book/lines.onnx`) run with ONNX Runtime.
public final class LineFinder: @unchecked Sendable {
    let session: OnnxSession
    let inputName: String

    static let mean: [Float] = [0.485, 0.456, 0.406]
    static let std: [Float] = [0.229, 0.224, 0.225]
    static let small = 160  // images less tall than this are enlarged to this height before detection...
    static let maxZoom = 4.0  // ...by at most this much
    static let margin = 8  // pixels of edge added around a small image first, so lines touching its edge are found
    static let longSide = 960
    static let threshold: Float = 0.3  // pixel probability that counts as text
    static let boxThreshold = 0.6  // mean probability inside a box to keep it
    static let unclipRatio = 1.5  // how far to grow the shrunk text kernel back
    static let maxCandidates = 1000
    static let minSize = 3.0

    public init(session: OnnxSession) {
        self.session = session
        inputName = session.inputNames[0]
    }

    /// `gray`: an 8-bit image. Returns line boxes in its pixels. Small images get a margin and are enlarged first.
    public func detect(_ gray: Gray) throws -> [Box] {
        if gray.height >= Self.small { return try detectRaw(gray) }
        let padded = gray.padReplicate(Self.margin)
        let scale = min(Self.maxZoom, Double(Self.small) / Double(padded.height))
        let big = scale > 1 ? padded.resized(scale: scale, .cubic) : padded
        let m = Double(Self.margin)
        return try detectRaw(big).compactMap { b in
            let x0 = max(0, b.x0 / scale - m)
            let y0 = max(0, b.y0 / scale - m)
            let x1 = min(Double(gray.width), b.x1 / scale - m)
            let y1 = min(Double(gray.height), b.y1 / scale - m)
            return x1 - x0 >= 2 && y1 - y0 >= 2 ? Box(x0, y0, x1, y1) : nil
        }
    }

    func detectRaw(_ gray: Gray) throws -> [Box] {
        let (input, shape) = preprocess(gray)
        let out = try session.run([(inputName, .float(input, shape))])[0]  // [1, 1, H, W]
        let ph = out.shape[2]
        let pw = out.shape[3]
        return boxesFromMap(out.floats, ph, pw, gray.width, gray.height).map { quad in
            Box(quad.map(\.x).min()!, quad.map(\.y).min()!, quad.map(\.x).max()!, quad.map(\.y).max()!)
        }
    }

    /// Resize (long side at most 960, both sides multiples of 32), 3 channels, ImageNet normalisation; NCHW.
    func preprocess(_ gray: Gray) -> ([Float], [Int64]) {
        let h = gray.height
        let w = gray.width
        let ratio = max(h, w) > Self.longSide ? Double(Self.longSide) / Double(max(h, w)) : 1
        let rh = max(pyRound(Double(Int(Double(h) * ratio)) / 32) * 32, 32)
        let rw = max(pyRound(Double(Int(Double(w) * ratio)) / 32) * 32, 32)
        // the three BGR channels of a gray image are equal, so resizing the gray image gives each of them
        let img = rh != h || rw != w ? gray.resized(width: rw, height: rh, .linear) : gray
        let plane = rh * rw
        var out = [Float](repeating: 0, count: 3 * plane)
        for c in 0..<3 {
            for i in 0..<plane { out[c * plane + i] = (Float(img.pixels[i]) / 255 - Self.mean[c]) / Self.std[c] }
        }
        return (out, [1, 3, Int64(rh), Int64(rw)])
    }

    /// DBNet post-processing: text-probability map -> quadrilaterals in image pixels.
    func boxesFromMap(_ prob: [Float], _ ph: Int, _ pw: Int, _ width: Int, _ height: Int) -> [[Point2]] {
        let mask = Mask(height: ph, width: pw, data: prob.map { $0 > Self.threshold })
        let sx = Double(width) / Double(pw)
        let sy = Double(height) / Double(ph)
        var out: [[Point2]] = []
        for contour in Contours.borders(mask).prefix(Self.maxCandidates) {
            let (points, shortSide) = Self.miniBox(contour.points, hole: contour.hole)
            if shortSide < Self.minSize || Self.meanScore(prob, ph, pw, points) < Self.boxThreshold { continue }
            let (grown, grownShort) = Self.miniBox(Self.unclip(points, Self.unclipRatio))
            if grownShort < Self.minSize + 2 { continue }
            out.append(grown.map { p in
                Point2(Double(Int(min(max((p.x * sx).rounded(.toNearestOrEven), 0), Double(width)))),
                       Double(Int(min(max((p.y * sy).rounded(.toNearestOrEven), 0), Double(height)))))
            })
        }
        return out
    }

    /// Minimum-area rectangle, corners ordered top-left, top-right, bottom-right, bottom-left (float32 like cv2).
    static func miniBox(_ points: [Point2], hole: Bool = false) -> ([Point2], Double) {
        let rect = Contours.minAreaRect(points, hole: hole)
        let p = stableSorted(rect.corners) { $0.x }
        let left = p[1].y > p[0].y ? (p[0], p[1]) : (p[1], p[0])  // (top, bottom)
        let right = p[3].y > p[2].y ? (p[2], p[3]) : (p[3], p[2])
        return ([left.0, right.0, right.1, left.1], rect.shortSide)
    }

    static func meanScore(_ prob: [Float], _ h: Int, _ w: Int, _ box: [Point2]) -> Double {
        let x0 = max(0, min(Int(box.map(\.x).min()!.rounded(.down)), w - 1))
        let x1 = max(0, min(Int(box.map(\.x).max()!.rounded(.up)), w - 1))
        let y0 = max(0, min(Int(box.map(\.y).min()!.rounded(.down)), h - 1))
        let y1 = max(0, min(Int(box.map(\.y).max()!.rounded(.up)), h - 1))
        let mw = x1 - x0 + 1
        let mh = y1 - y0 + 1
        let mask = Contours.fill(box.map { (Int($0.x - Double(x0)), Int($0.y - Double(y0))) }, mw, mh)
        var sum = 0.0
        var count = 0
        for y in 0..<mh {
            for x in 0..<mw where mask[y, x] {
                sum += Double(prob[(y + y0) * w + x + x0])
                count += 1
            }
        }
        return count == 0 ? 0 : sum / Double(count)
    }

    /// Grow the shrunk text kernel back to the full line (DBNet's 'unclip'), as pyclipper's round offset does.
    static func unclip(_ box: [Point2], _ ratio: Double) -> [Point2] {
        let distance = Contours.area(box) * ratio / Contours.perimeter(box)
        return Clipper.offsetRound(box.map { (Int64($0.x), Int64($0.y)) }, distance).map { Point2(Double($0.0), Double($0.1)) }
    }
}

/// The part of Clipper 6 (ClipperOffset, round joins, one closed polygon) that DBNet's unclip uses.
enum Clipper {
    static let arcTolerance = 0.25

    static func round(_ v: Double) -> Int64 { v < 0 ? Int64(v - 0.5) : Int64(v + 0.5) }

    static func area(_ poly: [(Int64, Int64)]) -> Double {
        var a = 0.0
        var j = poly.count - 1
        for i in poly.indices {
            a += (Double(poly[j].0) + Double(poly[i].0)) * (Double(poly[j].1) - Double(poly[i].1))
            j = i
        }
        return -a * 0.5
    }

    static func offsetRound(_ points: [(Int64, Int64)], _ delta: Double) -> [(Int64, Int64)] {
        // clean up: drop repeated points (and a closing point equal to the first), orient positively
        var src = points.enumerated().filter { $0.offset == 0 || $0.element != points[$0.offset - 1] }.map(\.element)
        if src.count > 1 && src.first! == src.last! { src.removeLast() }
        if src.count < 3 || delta <= 0 { return src }
        if area(src) < 0 { src.reverse() }

        var steps = Double.pi / acos(1 - arcTolerance / abs(delta))
        if steps > abs(delta) * Double.pi { steps = abs(delta) * Double.pi }  // ie excessive precision check
        let sinStep = sin(2 * Double.pi / steps)
        let cosStep = cos(2 * Double.pi / steps)
        let stepsPerRad = steps / (2 * Double.pi)

        let n = src.count
        let normals: [(Double, Double)] = (0..<n).map { j in
            let a = src[j]
            let b = src[(j + 1) % n]
            let dx = Double(b.0 - a.0)
            let dy = Double(b.1 - a.1)
            if dx == 0 && dy == 0 { return (0, 0) }
            let f = 1 / (dx * dx + dy * dy).squareRoot()
            return (dy * f, -dx * f)
        }
        var out: [(Int64, Int64)] = []
        func add(_ x: Double, _ y: Double) { out.append((round(x), round(y))) }
        var k = n - 1
        for j in 0..<n {
            let p = (Double(src[j].0), Double(src[j].1))
            let nk = normals[k]
            let nj = normals[j]
            var sinA = nk.0 * nj.1 - nj.0 * nk.1
            if abs(sinA * delta) < 1 {
                let cosA = nk.0 * nj.0 + nj.1 * nk.1
                if cosA > 0 {  // angle close to 0 degrees
                    add(p.0 + nk.0 * delta, p.1 + nk.1 * delta)
                    k = j
                    continue
                }
            } else if sinA > 1 {
                sinA = 1
            } else if sinA < -1 {
                sinA = -1
            }
            if sinA * delta < 0 {  // concave corner
                add(p.0 + nk.0 * delta, p.1 + nk.1 * delta)
                out.append(src[j])
                add(p.0 + nj.0 * delta, p.1 + nj.1 * delta)
            } else {  // round join
                let a = atan2(sinA, nk.0 * nj.0 + nk.1 * nj.1)
                let count = max(Int64((stepsPerRad * abs(a) + 0.5).rounded(.down)), 1)
                var x = nk.0
                var y = nk.1
                for _ in 0..<count {
                    add(p.0 + x * delta, p.1 + y * delta)
                    let x2 = x
                    x = x * cosStep - sinStep * y
                    y = x2 * sinStep + y * cosStep
                }
                add(p.0 + nj.0 * delta, p.1 + nj.1 * delta)
            }
            k = j
        }
        return out
    }
}
