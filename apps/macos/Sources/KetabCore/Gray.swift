// SPDX-License-Identifier: Apache-2.0
// Derived from OpenCV 5.1 (Apache-2.0, https://github.com/opencv/opencv): imgproc's resize, box filter, median,
// threshold and morphology, and geometry's convex hull and rotating calipers. Modified: ported from C++ to Swift.
// See NOTICE in the repository root.
// The OpenCV operations the Ketab OCR pipeline uses, rewritten in Swift so the app needs no OpenCV. Each one follows
// OpenCV's own algorithm, including its fixed-point arithmetic and rounding, so the results equal cv2's;
// Tests/KetabCoreTests/OpenCvTests.swift checks them against cv2 output (tools/opencv_fixtures.py).
import Foundation

/// An 8-bit gray image, row-major.
public struct Gray: Sendable, Equatable {
    public let width: Int
    public let height: Int
    public var pixels: [UInt8]

    public init(width: Int, height: Int, pixels: [UInt8]) {
        precondition(pixels.count == width * height)
        self.width = width
        self.height = height
        self.pixels = pixels
    }

    public init(width: Int, height: Int, value: UInt8 = 0) {
        self.init(width: width, height: height, pixels: [UInt8](repeating: value, count: width * height))
    }

    @inline(__always) public subscript(y: Int, x: Int) -> UInt8 {
        get { pixels[y * width + x] }
        set { pixels[y * width + x] = newValue }
    }

    /// The part `x0..<x1`, `y0..<y1`.
    public func crop(x0: Int, y0: Int, x1: Int, y1: Int) -> Gray {
        var out = [UInt8](repeating: 0, count: (x1 - x0) * (y1 - y0))
        pixels.withUnsafeBufferPointer { src in
            for y in y0..<y1 {
                for x in x0..<x1 { out[(y - y0) * (x1 - x0) + x - x0] = src[y * width + x] }
            }
        }
        return Gray(width: x1 - x0, height: y1 - y0, pixels: out)
    }

    /// cv2.copyMakeBorder with BORDER_REPLICATE, `m` pixels on every side.
    public func padReplicate(_ m: Int) -> Gray {
        let w = width + 2 * m
        let h = height + 2 * m
        var out = [UInt8](repeating: 0, count: w * h)
        for y in 0..<h {
            let sy = min(max(y - m, 0), height - 1)
            for x in 0..<w { out[y * w + x] = pixels[sy * width + min(max(x - m, 0), width - 1)] }
        }
        return Gray(width: w, height: h, pixels: out)
    }

    /// The mean absolute difference to an image of the same size (cv2.mean(cv2.absdiff(a, b))).
    public func meanAbsDiff(_ other: Gray) -> Double {
        precondition(width == other.width && height == other.height)
        var total = 0
        for i in pixels.indices { total += abs(Int(pixels[i]) - Int(other.pixels[i])) }
        return Double(total) / Double(max(1, pixels.count))
    }
}

/// OpenCV's cvRound for floats and doubles: round half to even.
@inline(__always) func cvRound(_ v: Double) -> Int { Int(v.rounded(.toNearestOrEven)) }
@inline(__always) func cvRound(_ v: Float) -> Int { Int(v.rounded(.toNearestOrEven)) }
@inline(__always) func saturate8(_ v: Int) -> UInt8 { UInt8(clamping: v) }
@inline(__always) func saturate16(_ v: Int) -> Int16 { Int16(clamping: v) }

// MARK: - resize

public enum Interpolation: Sendable { case linear, cubic, area }

private let coefBits = 11
private let coefScale = 1 << coefBits  // INTER_RESIZE_COEF_SCALE

extension Gray {
    /// cv2.resize(src, (width, height), interpolation=...).
    public func resized(width dw: Int, height dh: Int, _ interpolation: Interpolation) -> Gray {
        resized(dw, dh, Double(dw) / Double(width), Double(dh) / Double(height), interpolation)
    }

    /// cv2.resize(src, None, fx=scale, fy=scale, interpolation=...): OpenCV then uses `scale` itself, not the ratio of
    /// the rounded sizes.
    public func resized(scale: Double, _ interpolation: Interpolation) -> Gray {
        resized(cvRound(Double(width) * scale), cvRound(Double(height) * scale), scale, scale, interpolation)
    }

    private func resized(_ dw: Int, _ dh: Int, _ invScaleX: Double, _ invScaleY: Double, _ interpolation: Interpolation) -> Gray {
        if dw == width && dh == height { return self }
        let scaleX = 1 / invScaleX
        let scaleY = 1 / invScaleY
        let iscaleX = Int(clamping: cvRound(scaleX))
        let iscaleY = Int(clamping: cvRound(scaleY))
        let areaFast = abs(scaleX - Double(iscaleX)) < Double.ulpOfOne && abs(scaleY - Double(iscaleY)) < Double.ulpOfOne
        var mode = interpolation
        if mode == .linear && areaFast && iscaleX == 2 && iscaleY == 2 { mode = .area }  // as OpenCV: the same result
        if mode == .area && scaleX >= 1 && scaleY >= 1 {
            return areaFast ? resizeAreaFast(dw, dh, iscaleX, iscaleY) : resizeArea(dw, dh, scaleX, scaleY)
        }
        return resizeGeneric(dw, dh, mode, scaleX, scaleY, invScaleX, invScaleY)
    }

    /// Whole-pixel shrinking: each output pixel is the mean of a block.
    private func resizeAreaFast(_ dw: Int, _ dh: Int, _ sx: Int, _ sy: Int) -> Gray {
        var out = [UInt8](repeating: 0, count: dw * dh)
        let area = sx * sy
        let scale = 1 / Float(area)
        for dy in 0..<dh {
            for dx in 0..<dw {
                let x0 = dx * sx
                let y0 = dy * sy
                if x0 + sx <= width && y0 + sy <= height {
                    var sum = 0
                    for y in y0..<(y0 + sy) { for x in x0..<(x0 + sx) { sum += Int(pixels[y * width + x]) } }
                    out[dy * dw + dx] = (sx == 2 && sy == 2) ? UInt8((sum + 2) >> 2) : saturate8(cvRound(Float(sum) * scale))
                } else {  // a block past the edge: the mean of the pixels inside
                    var sum = 0
                    var count = 0
                    for y in y0..<min(y0 + sy, height) {
                        for x in x0..<min(x0 + sx, width) { sum += Int(pixels[y * width + x]); count += 1 }
                    }
                    out[dy * dw + dx] = saturate8(cvRound(Float(sum) / Float(max(count, 1))))
                }
            }
        }
        return Gray(width: dw, height: dh, pixels: out)
    }

    private struct Alpha { let di: Int; let si: Int; let alpha: Float }

    private static func areaTable(_ ssize: Int, _ dsize: Int, _ scale: Double) -> [Alpha] {
        var tab: [Alpha] = []
        for dx in 0..<dsize {
            let fsx1 = Double(dx) * scale
            let fsx2 = fsx1 + scale
            let cellWidth = min(scale, Double(ssize) - fsx1)
            var sx1 = Int(fsx1.rounded(.up))
            var sx2 = Int(fsx2.rounded(.down))
            sx2 = min(sx2, ssize - 1)
            sx1 = min(sx1, sx2)
            if Double(sx1) - fsx1 > 1e-3 { tab.append(Alpha(di: dx, si: sx1 - 1, alpha: Float((Double(sx1) - fsx1) / cellWidth))) }
            if sx1 < sx2 { for sx in sx1..<sx2 { tab.append(Alpha(di: dx, si: sx, alpha: Float(1.0 / cellWidth))) } }
            if fsx2 - Double(sx2) > 1e-3 {
                tab.append(Alpha(di: dx, si: sx2, alpha: Float(min(min(fsx2 - Double(sx2), 1.0), cellWidth) / cellWidth)))
            }
        }
        return tab
    }

    /// Shrinking by a fraction: area-weighted means, in float as OpenCV accumulates them.
    private func resizeArea(_ dw: Int, _ dh: Int, _ scaleX: Double, _ scaleY: Double) -> Gray {
        let xtab = Gray.areaTable(width, dw, scaleX)
        let ytab = Gray.areaTable(height, dh, scaleY)
        var out = [UInt8](repeating: 0, count: dw * dh)
        var buf = [Float](repeating: 0, count: dw)
        var sum = [Float](repeating: 0, count: dw)
        var prev = -1
        let vectorEnd = dw > 4 ? (dw - 1) / 4 * 4 : 0
        pixels.withUnsafeBufferPointer { src in
            for entry in ytab {
                let beta = entry.alpha
                for i in 0..<dw { buf[i] = 0 }
                let row = entry.si * width
                for a in xtab { buf[a.di] = fmaf(Float(src[row + a.si]), a.alpha, buf[a.di]) }  // clang fuses this on arm64
                if entry.di != prev {
                    if prev >= 0 { for i in 0..<dw { out[prev * dw + i] = saturate8(cvRound(sum[i])) } }
                    for i in 0..<dw { sum[i] = beta * buf[i] }
                    prev = entry.di
                } else {
                    // OpenCV: a vector loop (multiply, then add) while i + 4 < width, then a fused scalar tail
                    for i in 0..<dw { sum[i] = i < vectorEnd ? sum[i] + beta * buf[i] : fmaf(beta, buf[i], sum[i]) }
                }
            }
        }
        if prev >= 0 { for i in 0..<dw { out[prev * dw + i] = saturate8(cvRound(sum[i])) } }
        return Gray(width: dw, height: dh, pixels: out)
    }

    private static func cubicCoefficients(_ x: Float) -> [Float] {
        let a: Float = -0.75
        var c = [Float](repeating: 0, count: 4)
        c[0] = ((a * (x + 1) - 5 * a) * (x + 1) + 8 * a) * (x + 1) - 4 * a
        c[1] = ((a + 2) * x - (a + 3)) * x * x + 1
        c[2] = ((a + 2) * (1 - x) - (a + 3)) * (1 - x) * (1 - x) + 1
        c[3] = 1 - c[0] - c[1] - c[2]
        return c
    }

    /// Linear and cubic (and area when enlarging), in OpenCV's 11-bit fixed point for 8-bit images.
    private func resizeGeneric(_ dw: Int, _ dh: Int, _ mode: Interpolation, _ scaleX: Double, _ scaleY: Double,
                               _ invScaleX: Double, _ invScaleY: Double) -> Gray {
        let k = mode == .cubic ? 4 : 2
        let k2 = k / 2
        let areaMode = mode == .area

        func table(_ dsize: Int, _ ssize: Int, _ scale: Double, _ inv: Double) -> (ofs: [Int], coef: [Int16]) {
            var ofs = [Int](repeating: 0, count: dsize)
            var coef = [Int16](repeating: 0, count: dsize * k)
            for d in 0..<dsize {
                var f: Float
                var s: Int
                if !areaMode {
                    f = Float((Double(d) + 0.5) * scale - 0.5)
                    s = Int(f.rounded(.down))
                    f -= Float(s)
                } else {
                    s = Int((Double(d) * scale).rounded(.down))
                    f = Float(Double(d + 1) - Double(s + 1) * inv)
                    f = f <= 0 ? 0 : f - f.rounded(.down)
                }
                if s < k2 - 1, mode != .cubic, s < 0 { f = 0; s = 0 }
                if s + k2 >= ssize, mode != .cubic, s >= ssize - 1 { f = 0; s = ssize - 1 }
                ofs[d] = s
                let c: [Float] = mode == .cubic ? Gray.cubicCoefficients(f) : [1 - f, f]
                for j in 0..<k { coef[d * k + j] = saturate16(cvRound(c[j] * Float(coefScale))) }
            }
            return (ofs, coef)
        }

        let (xofs, alpha) = table(dw, width, scaleX, invScaleX)
        let (yofs, beta) = table(dh, height, scaleY, invScaleY)
        // one horizontally resized source row, as ints (cached: neighbouring output rows share source rows)
        var rows: [Int: [Int32]] = [:]
        func hrow(_ sy: Int) -> [Int32] {
            if let r = rows[sy] { return r }
            var d = [Int32](repeating: 0, count: dw)
            let base = sy * width
            for dx in 0..<dw {
                let sx = xofs[dx] - (k2 - 1)
                var v: Int32 = 0
                for j in 0..<k {
                    let sxj = min(max(sx + j, 0), width - 1)
                    v += Int32(pixels[base + sxj]) * Int32(alpha[dx * k + j])
                }
                d[dx] = v
            }
            if rows.count > 8 { rows.removeAll(keepingCapacity: true) }
            rows[sy] = d
            return d
        }
        var out = [UInt8](repeating: 0, count: dw * dh)
        let shift = 2 * coefBits
        let delta = 1 << (shift - 1)
        let scale = 1 / Float(coefScale * coefScale)
        let vectorEnd = dw >= 8 ? (dw - 8) / 8 * 8 + 8 : 0  // OpenCV's NEON loop: blocks of 8 while x <= width - 8
        for dy in 0..<dh {
            let sy0 = yofs[dy] - (k2 - 1)
            let src = (0..<k).map { hrow(min(max(sy0 + $0, 0), height - 1)) }
            if mode == .cubic {
                // the vector loop works in float with fused multiply-adds; the rest of the row in fixed point
                let b = (0..<4).map { Float(beta[dy * 4 + $0]) * scale }
                for dx in 0..<dw {
                    if dx < vectorEnd {
                        var v = Float(src[3][dx]) * b[3]
                        v = fmaf(Float(src[2][dx]), b[2], v)
                        v = fmaf(Float(src[1][dx]), b[1], v)
                        v = fmaf(Float(src[0][dx]), b[0], v)
                        out[dy * dw + dx] = saturate8(Int(clamping: cvRound(v)))
                    } else {
                        var v = 0
                        for j in 0..<4 { v += Int(src[j][dx]) * Int(beta[dy * 4 + j]) }
                        out[dy * dw + dx] = saturate8((v + delta) >> shift)
                    }
                }
            } else {
                // OpenCV 5's 8-bit linear rows: ((b0 * (S0 >> 4)) >> 16) + ((b1 * (S1 >> 4)) >> 16), rounded by 2 bits
                let b0 = Int(beta[dy * 2]), b1 = Int(beta[dy * 2 + 1])
                for dx in 0..<dw {
                    let v = ((b0 * (Int(src[0][dx]) >> 4)) >> 16) + ((b1 * (Int(src[1][dx]) >> 4)) >> 16)
                    out[dy * dw + dx] = saturate8((v + 2) >> 2)
                }
            }
        }
        return Gray(width: dw, height: dh, pixels: out)
    }
}

// MARK: - filters

extension Gray {
    /// cv2.blur(src, (k, k)): the mean over a k x k box, BORDER_REFLECT_101.
    public func boxBlur(_ k: Int) -> Gray {
        let r = k / 2
        func reflect(_ i: Int, _ n: Int) -> Int {
            if n == 1 { return 0 }
            var i = i
            while i < 0 || i >= n { i = i < 0 ? -i : 2 * n - 2 - i }
            return i
        }
        // horizontal sums, then vertical sums of those
        var rowSums = [Int32](repeating: 0, count: width * height)
        for y in 0..<height {
            let base = y * width
            var s = 0
            for j in -r...r { s += Int(pixels[base + reflect(j, width)]) }
            rowSums[base] = Int32(s)
            if width > 1 {
                for x in 1..<width {
                    s += Int(pixels[base + reflect(x + r, width)]) - Int(pixels[base + reflect(x - r - 1, width)])
                    rowSums[base + x] = Int32(s)
                }
            }
        }
        let area = k * k
        var out = [UInt8](repeating: 0, count: width * height)
        // OpenCV: 16-bit sums with a 23-bit fixed-point divide when the box holds at most 256 pixels, else a double scale
        var divScale = 1
        var divDelta = 0
        if area <= 256 {
            let d = area
            var scalef = Double(1 << 23) / Double(d)
            divScale = Int(scalef.rounded(.down))
            scalef -= Double(divScale)
            divDelta = d / 2
            if scalef < 0.5 { divDelta += 1 } else { divScale += 1 }
        }
        let scale = 1.0 / Double(area)
        for x in 0..<width {
            var s = 0
            for j in -r...r { s += Int(rowSums[reflect(j, height) * width + x]) }
            for y in 0..<height {
                if y > 0 { s += Int(rowSums[reflect(y + r, height) * width + x]) - Int(rowSums[reflect(y - r - 1, height) * width + x]) }
                out[y * width + x] = area <= 256 ? UInt8(clamping: ((s + divDelta) * divScale) >> 23) : saturate8(cvRound(Double(s) * scale))
            }
        }
        return Gray(width: width, height: height, pixels: out)
    }

    /// cv2.medianBlur(src, 3), BORDER_REPLICATE.
    public func median3() -> Gray {
        var out = [UInt8](repeating: 0, count: width * height)
        var v = [UInt8](repeating: 0, count: 9)
        for y in 0..<height {
            for x in 0..<width {
                var n = 0
                for dy in -1...1 {
                    let yy = min(max(y + dy, 0), height - 1)
                    for dx in -1...1 { v[n] = pixels[yy * width + min(max(x + dx, 0), width - 1)]; n += 1 }
                }
                v.sort()
                out[y * width + x] = v[4]
            }
        }
        return Gray(width: width, height: height, pixels: out)
    }

    /// The threshold cv2.threshold(..., THRESH_OTSU) picks.
    public func otsu() -> Double {
        var h = [Int](repeating: 0, count: 256)
        for p in pixels { h[Int(p)] += 1 }
        let scale = 1.0 / Double(pixels.count)
        var mu = 0.0
        for i in 0..<256 { mu += Double(i) * Double(h[i]) }
        mu *= scale
        var mu1 = 0.0, q1 = 0.0, maxSigma = 0.0, maxVal = 0.0
        let eps = Double(Float.ulpOfOne)
        for i in 0..<256 {
            let p = Double(h[i]) * scale
            mu1 *= q1
            q1 += p
            let q2 = 1 - q1
            if min(q1, q2) < eps || max(q1, q2) > 1 - eps { continue }
            mu1 = (mu1 + Double(i) * p) / q1
            let mu2 = (mu - q1 * mu1) / q2
            let sigma = q1 * q2 * (mu1 - mu2) * (mu1 - mu2)
            if sigma > maxSigma { maxSigma = sigma; maxVal = Double(i) }
        }
        return maxVal
    }
}

// MARK: - morphology

enum EllipseMorph {
    /// Chord half-widths of cv2.getStructuringElement(MORPH_ELLIPSE, (k, k)), for kernel rows dy = -r...r.
    static func chords(_ k: Int) -> [Int] {
        let r = k / 2
        let c = k / 2
        let inv = r > 0 ? 1.0 / Double(r * r) : 0
        return (0..<k).map { i in
            let dy = i - r
            let dx = cvRound(Double(c) * (Double(r * r - dy * dy) * inv).squareRoot())
            let j1 = max(c - dx, 0)
            let j2 = min(c + dx + 1, k)
            return (j2 - j1 - 1) / 2
        }
    }

    /// Grayscale closing (dilate, then erode) by the k x k ellipse, pixels outside the image ignored, as
    /// cv2.morphologyEx(MORPH_CLOSE) with its default border; fast for very large kernels (see the Kotlin port).
    static func close(_ src: Gray, _ k: Int) -> Gray {
        let chord = chords(k)
        let input = src.pixels.map { Int32($0) }
        let closed = apply(apply(input, src.height, src.width, chord, max: true), src.height, src.width, chord, max: false)
        return Gray(width: src.width, height: src.height, pixels: closed.map { UInt8($0) })
    }

    private static func apply(_ src: [Int32], _ h: Int, _ w: Int, _ chord: [Int], max isMax: Bool) -> [Int32] {
        let r = chord.count / 2
        let widest = chord.max()!
        var out = [Int32](repeating: isMax ? 0 : 255, count: h * w)
        let threads = Swift.max(1, Swift.min(ProcessInfo.processInfo.activeProcessorCount, h / 16))
        out.withUnsafeMutableBufferPointer { outBuf in
            let outPtr = outBuf.baseAddress!
            src.withUnsafeBufferPointer { srcBuf in
                let srcPtr = srcBuf.baseAddress!
                DispatchQueue.concurrentPerform(iterations: threads) { t in
                    let y0 = h * t / threads
                    let y1 = h * (t + 1) / threads
                    var cur = [Int32](repeating: 0, count: w)
                    var next = [Int32](repeating: 0, count: w)
                    for sy in Swift.max(0, y0 - r)..<Swift.min(h, y1 + r) {
                        let dyLo = sy - Swift.min(y1 - 1, sy + r)
                        let dyHi = sy - Swift.max(y0, sy - r)
                        if dyLo > dyHi { continue }
                        var need = 0
                        for dy in dyLo...dyHi { need = Swift.max(need, chord[r + dy]) }
                        for x in 0..<w { cur[x] = srcPtr[sy * w + x] }
                        var c = 0
                        while true {
                            for dy in dyLo...dyHi where chord[r + dy] == c {
                                let o = (sy - dy) * w
                                for x in 0..<w {
                                    let v = cur[x]
                                    if isMax ? v > outPtr[o + x] : v < outPtr[o + x] { outPtr[o + x] = v }
                                }
                            }
                            if c == need || c == widest { break }
                            grow(cur, w, isMax, &next)
                            swap(&cur, &next)
                            c += 1
                        }
                    }
                }
            }
        }
        return out
    }

    private static func grow(_ src: [Int32], _ w: Int, _ isMax: Bool, _ dst: inout [Int32]) {
        if w == 1 { dst[0] = src[0]; return }
        func pick(_ a: Int32, _ b: Int32) -> Int32 { isMax ? Swift.max(a, b) : Swift.min(a, b) }
        dst[0] = pick(src[0], src[1])
        if w > 2 { for x in 1..<(w - 1) { dst[x] = pick(src[x - 1], pick(src[x], src[x + 1])) } }
        dst[w - 1] = pick(src[w - 2], src[w - 1])
    }
}

extension Gray {
    /// cv2.morphologyEx(src, MORPH_CLOSE, getStructuringElement(MORPH_ELLIPSE, (k, k))).
    public func closeEllipse(_ k: Int) -> Gray { EllipseMorph.close(self, k) }
}

// MARK: - regions and shapes

/// A row-major boolean image: `true` = ink (set).
public struct Mask: Sendable {
    public let height: Int
    public let width: Int
    public var data: [Bool]

    public init(height: Int, width: Int, data: [Bool]? = nil) {
        self.height = height
        self.width = width
        self.data = data ?? [Bool](repeating: false, count: height * width)
    }

    @inline(__always) public subscript(y: Int, x: Int) -> Bool {
        get { data[y * width + x] }
        set { data[y * width + x] = newValue }
    }

    public func rowCount(_ y: Int, _ x0: Int = 0, _ x1: Int? = nil) -> Int {
        var n = 0
        let end = min(width, x1 ?? width)
        var x = max(0, x0)
        while x < end { if data[y * width + x] { n += 1 }; x += 1 }
        return n
    }

    public func columnAny(_ x: Int, _ y0: Int, _ y1: Int) -> Bool {
        var y = max(0, y0)
        while y < min(height, y1) { if data[y * width + x] { return true }; y += 1 }
        return false
    }

    public func count() -> Int { data.reduce(0) { $0 + ($1 ? 1 : 0) } }

    /// Labels of the 8-connected parts (0 = not set; parts numbered from 1) and how many labels there are, background
    /// included, as cv2.connectedComponents(connectivity=8) counts them (its numbering may differ).
    public func components() -> (labels: [Int32], count: Int) {
        var labels = [Int32](repeating: 0, count: data.count)
        var next: Int32 = 1
        var stack: [Int] = []
        for start in data.indices where data[start] && labels[start] == 0 {
            labels[start] = next
            stack.append(start)
            while let i = stack.popLast() {
                let y = i / width
                let x = i % width
                for dy in -1...1 {
                    let yy = y + dy
                    if yy < 0 || yy >= height { continue }
                    for dx in -1...1 {
                        let xx = x + dx
                        if xx < 0 || xx >= width { continue }
                        let j = yy * width + xx
                        if data[j] && labels[j] == 0 { labels[j] = next; stack.append(j) }
                    }
                }
            }
            next += 1
        }
        return (labels, Int(next))
    }
}

public struct Point2: Sendable, Equatable {
    public var x: Double
    public var y: Double
    public init(_ x: Double, _ y: Double) { self.x = x; self.y = y }
}

enum Contours {
    /// The point sets of cv2.findContours(mask, RETR_LIST, CHAIN_APPROX_SIMPLE) as far as their convex hulls go (all
    /// the line finder uses them for): the outer border of each 8-connected part, and the border of each hole
    /// (a 4-connected unset region enclosed by a part) along the set pixels around it. Pixels outside are unset.
    static func borders(_ mask: Mask) -> [(points: [Point2], hole: Bool)] {
        let w = mask.width
        let h = mask.height
        var out: [(points: [Point2], hole: Bool)] = []
        // outer borders: set pixels with an unset 4-neighbour, grouped by 8-connected part
        let (labels, count) = mask.components()
        var parts = [[Point2]](repeating: [], count: count)
        func unsetAt(_ y: Int, _ x: Int) -> Bool { y < 0 || y >= h || x < 0 || x >= w || !mask.data[y * w + x] }
        for y in 0..<h {
            for x in 0..<w where mask.data[y * w + x] {
                if unsetAt(y - 1, x) || unsetAt(y + 1, x) || unsetAt(y, x - 1) || unsetAt(y, x + 1) {
                    parts[Int(labels[y * w + x])].append(Point2(Double(x), Double(y)))
                }
            }
        }
        out += parts.dropFirst().filter { !$0.isEmpty }.map { ($0, false) }
        // holes: 4-connected unset regions that do not reach the edge
        var hole = [Int32](repeating: 0, count: w * h)
        var next: Int32 = 1
        var stack: [Int] = []
        for start in 0..<(w * h) where !mask.data[start] && hole[start] == 0 {
            var cells: [Int] = []
            var open = false
            hole[start] = next
            stack.append(start)
            while let i = stack.popLast() {
                cells.append(i)
                let y = i / w
                let x = i % w
                if y == 0 || y == h - 1 || x == 0 || x == w - 1 { open = true }
                for (yy, xx) in [(y - 1, x), (y + 1, x), (y, x - 1), (y, x + 1)] where yy >= 0 && yy < h && xx >= 0 && xx < w {
                    let j = yy * w + xx
                    if !mask.data[j] && hole[j] == 0 { hole[j] = next; stack.append(j) }
                }
            }
            next += 1
            if open { continue }
            var border = Set<Int>()
            for i in cells {
                let y = i / w
                let x = i % w
                for (yy, xx) in [(y - 1, x), (y + 1, x), (y, x - 1), (y, x + 1)] where yy >= 0 && yy < h && xx >= 0 && xx < w {
                    if mask.data[yy * w + xx] { border.insert(yy * w + xx) }
                }
            }
            out.append((border.sorted().map { Point2(Double($0 % w), Double($0 / w)) }, true))
        }
        return out
    }

    static func cross(_ o: Point2, _ a: Point2, _ b: Point2) -> Double { (a.x - o.x) * (b.y - o.y) - (a.y - o.y) * (b.x - o.x) }

    /// Convex hull (Andrew's monotone chain), counter-clockwise in a y-down image, no repeated points.
    static func hull(_ points: [Point2]) -> [Point2] {
        let p = points.sorted { $0.x != $1.x ? $0.x < $1.x : $0.y < $1.y }
        if p.count < 3 { return p }
        var lower: [Point2] = []
        for q in p {
            while lower.count >= 2 && cross(lower[lower.count - 2], lower[lower.count - 1], q) <= 0 { lower.removeLast() }
            lower.append(q)
        }
        var upper: [Point2] = []
        for q in p.reversed() {
            while upper.count >= 2 && cross(upper[upper.count - 2], upper[upper.count - 1], q) <= 0 { upper.removeLast() }
            upper.append(q)
        }
        return Array(lower.dropLast() + upper.dropLast())
    }

    /// cv2.minAreaRect + cv2.boxPoints: the four corners (float32 precision, as cv2) and the shorter side.
    /// OpenCV's rotating calipers (modules/geometry/src/rotcalipers.cpp), in float like the original, on the hull in
    /// the order cv2.convexHull gives it: rectangles of equal area are told apart by that order. An outer border's
    /// hull ends at the border's first pixel in raster order, where cv2 starts tracing it; a hole's begins at its top.
    static func minAreaRect(_ points: [Point2], hole: Bool = false) -> (corners: [Point2], shortSide: Double) {
        var h = hull(points)
        if h.count == 1 { return ([h[0], h[0], h[0], h[0]], 0) }
        if h.count == 2 {
            let a = h[0], b = h[1]
            return ([a, b, b, a], 0)
        }
        if hole {
            let top = h.indices.min { h[$0].y != h[$1].y ? h[$0].y < h[$1].y : h[$0].x < h[$1].x }!
            h = Array(h[top...] + h[..<top])
        } else if let start = points.min(by: { $0.y != $1.y ? $0.y < $1.y : $0.x < $1.x }),
                  let at = h.firstIndex(where: { $0.x == start.x && $0.y == start.y }) {
            h = Array(h[(at + 1)...] + h[...at])
        }
        let pts = h.map { (x: Float($0.x), y: Float($0.y)) }
        let n = pts.count
        var vect = [(x: Float, y: Float)](repeating: (0, 0), count: n)
        var inv = [Float](repeating: 0, count: n)
        var left = 0, bottom = 0, right = 0, top = 0
        var leftX = pts[0].x, rightX = pts[0].x, topY = pts[0].y, bottomY = pts[0].y
        var p0 = pts[0]
        for i in 0..<n {
            if p0.x < leftX { leftX = p0.x; left = i }
            if p0.x > rightX { rightX = p0.x; right = i }
            if p0.y > topY { topY = p0.y; top = i }
            if p0.y < bottomY { bottomY = p0.y; bottom = i }
            let p = pts[(i + 1) % n]
            let dx = Double(p.x - p0.x), dy = Double(p.y - p0.y)
            vect[i] = (Float(dx), Float(dy))
            inv[i] = Float(1 / (dx * dx + dy * dy).squareRoot())
            p0 = p
        }
        // the hull goes counter-clockwise in OpenCV's sense (clockwise = false), so orientation is 1
        var baseA: Float = 1, baseB: Float = 0
        var seq = [bottom, right, top, left]
        var minArea = Float.greatestFiniteMagnitude
        var best = (left: 0, a: Float(0), width: Float(0), b: Float(0), height: Float(0), bottom: 0)
        func isRight(_ v1: (x: Float, y: Float), _ v2: (x: Float, y: Float)) -> Bool { v1.y * v2.x + (-v1.x) * v2.y < 0 }
        for _ in 0..<n {
            let rot: [(x: Float, y: Float)] = [
                vect[seq[0]],
                (vect[seq[1]].y, -vect[seq[1]].x),
                (-vect[seq[2]].x, -vect[seq[2]].y),
                (-vect[seq[3]].y, vect[seq[3]].x),
            ]
            var main = 0
            for i in 1..<4 where isRight(rot[i], rot[main]) { main = i }
            let pi = seq[main]
            let leadX = vect[pi].x * inv[pi], leadY = vect[pi].y * inv[pi]
            switch main {
            case 0: baseA = leadX; baseB = leadY
            case 1: baseA = leadY; baseB = -leadX
            case 2: baseA = -leadX; baseB = -leadY
            default: baseA = -leadY; baseB = leadX
            }
            seq[main] = seq[main] + 1 == n ? 0 : seq[main] + 1
            var dx = pts[seq[1]].x - pts[seq[3]].x
            var dy = pts[seq[1]].y - pts[seq[3]].y
            let width = dx * baseA + dy * baseB
            dx = pts[seq[2]].x - pts[seq[0]].x
            dy = pts[seq[2]].y - pts[seq[0]].y
            let height = -dx * baseB + dy * baseA
            let area = width * height
            if area <= minArea {
                minArea = area
                best = (seq[3], baseA, width, baseB, height, seq[0])
            }
        }
        let a1 = best.a, b1 = best.b, a2 = -best.b, b2 = best.a
        let c1 = a1 * pts[best.left].x + pts[best.left].y * b1
        let c2 = a2 * pts[best.bottom].x + pts[best.bottom].y * b2
        let idet = 1 / (a1 * b2 - a2 * b1)
        let px = (c1 * b2 - c2 * b1) * idet, py = (a1 * c2 - a2 * c1) * idet
        let o1 = (x: a1 * best.width, y: b1 * best.width), o2 = (x: a2 * best.height, y: b2 * best.height)
        // cv::minAreaRect's RotatedRect, then RotatedRect::points
        let cx = px + (o1.x + o2.x) * 0.5, cy = py + (o1.y + o2.y) * 0.5
        var w = Float((Double(o2.x) * Double(o2.x) + Double(o2.y) * Double(o2.y)).squareRoot())
        var hgt = Float((Double(o1.x) * Double(o1.x) + Double(o1.y) * Double(o1.y)).squareRoot())
        var angle = -Double.pi / 2
        if o1.x == 0 && o1.y > 0 { swap(&w, &hgt) } else { angle = -atan2(Double(o1.x), Double(o1.y)) }
        return (boxPoints(cx: cx, cy: cy, w: w, h: hgt, degrees: Float(angle * 180 / Double.pi)), Double(min(w, hgt)))
    }

    /// cv::RotatedRect::points
    static func boxPoints(cx: Float, cy: Float, w: Float, h: Float, degrees: Float) -> [Point2] {
        let rad = Double(degrees) * Double.pi / 180
        let b = Float(cos(rad)) * 0.5, a = Float(sin(rad)) * 0.5
        let ah = a * h, aw = a * w, bh = b * h, bw = b * w
        return [(cx - ah - bw, cy + bh - aw), (cx + ah - bw, cy - bh - aw), (cx + ah + bw, cy - bh + aw), (cx - ah + bw, cy + bh + aw)]
            .map { Point2(Double($0.0), Double($0.1)) }
    }

    /// cv2.contourArea (absolute) and cv2.arcLength(closed: true).
    static func area(_ poly: [Point2]) -> Double {
        var a = 0.0
        for i in poly.indices {
            let p = poly[i], q = poly[(i + 1) % poly.count]
            a += p.x * q.y - q.x * p.y
        }
        return abs(a) / 2
    }

    static func perimeter(_ poly: [Point2]) -> Double {
        var l = 0.0
        for i in poly.indices {
            let p = poly[i], q = poly[(i + 1) % poly.count]
            l += ((q.x - p.x) * (q.x - p.x) + (q.y - p.y) * (q.y - p.y)).squareRoot()
        }
        return l
    }

    /// cv2.fillPoly of one convex polygon with integer corners into a w x h mask: the pixels inside or on its edges.
    static func fill(_ poly: [(Int, Int)], _ w: Int, _ h: Int) -> Mask {
        var mask = Mask(height: h, width: w)
        guard let minY = poly.map(\.1).min(), let maxY = poly.map(\.1).max() else { return mask }
        for y in max(0, minY)...min(h - 1, maxY) {
            var lo = Double.infinity
            var hi = -Double.infinity
            for i in poly.indices {
                let (x0, y0) = poly[i]
                let (x1, y1) = poly[(i + 1) % poly.count]
                if y0 == y1 {
                    if y == y0 { lo = min(lo, Double(min(x0, x1))); hi = max(hi, Double(max(x0, x1))) }
                    continue
                }
                if y < min(y0, y1) || y > max(y0, y1) { continue }
                let x = Double(x0) + Double(y - y0) * Double(x1 - x0) / Double(y1 - y0)
                lo = min(lo, x)
                hi = max(hi, x)
            }
            if lo > hi { continue }
            let a = max(0, Int(lo.rounded()))
            let b = min(w - 1, Int(hi.rounded()))
            if a <= b { for x in a...b { mask[y, x] = true } }
        }
        return mask
    }
}
