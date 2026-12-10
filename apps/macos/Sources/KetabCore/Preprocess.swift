// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the Kotlin port in apps/android). See NOTICE in the repository root.
import Foundation

/// A line box (x0, y0, x1, y1) in image pixels.
public struct Box: Sendable, Equatable {
    public var x0: Double, y0: Double, x1: Double, y1: Double
    public init(_ x0: Double, _ y0: Double, _ x1: Double, _ y1: Double) {
        self.x0 = x0; self.y0 = y0; self.x1 = x1; self.y1 = y1
    }
}

/// A rectangle in image pixels.
public struct PixelRect: Sendable, Equatable {
    public var x: Int, y: Int, width: Int, height: Int
}

enum Lines {
    static let gap = 0.15  // row gaps up to this (in line heights) are inside a line

    /// Row ranges [top, bottom) that hold a line of text. Thin bands next to a line (dots, vowel marks) join it, thin
    /// bands farther away are lines of smaller print (or specks, if very thin); a cut-off piece of another line at the
    /// top or bottom edge is dropped.
    static func textBands(_ ink: Mask) -> [[Int]] {
        let h = ink.height
        let w = ink.width
        let rows = (0..<h).map { Double(ink.rowCount($0)) > max(1, 0.003 * Double(w)) }
        var bandRuns = runs(rows) { $0 }.map { [$0.0, $0.1] }
        if bandRuns.isEmpty { return [] }
        var tallest = bandRuns.map { $0[1] - $0[0] }.max()!
        var joined = [bandRuns[0]]  // small gaps are inside a line (between letters, dots and marks)
        for r in bandRuns.dropFirst() {
            if Double(r[0] - joined[joined.count - 1][1]) <= max(1, gap * Double(tallest)) {
                joined[joined.count - 1][1] = r[1]
            } else {
                joined.append(r)
            }
        }
        bandRuns = joined
        tallest = bandRuns.map { $0[1] - $0[0] }.max()!
        var bands = bandRuns.filter { Double($0[1] - $0[0]) >= 0.4 * Double(tallest) }
        var lines: [[Int]] = []
        // thin runs, tallest first (a stable sort, as in Python)
        let thin = bandRuns.filter { Double($0[1] - $0[0]) < 0.4 * Double(tallest) }
        for r in stableSorted(thin, by: { $0[0] - $0[1] }) {
            let (a, b) = (r[0], r[1])
            let near = bands.indices.min { max(a - bands[$0][1], bands[$0][0] - b) < max(a - bands[$1][1], bands[$1][0] - b) }!
            if Double(max(a - bands[near][1], bands[near][0] - b)) <= 0.5 * Double(bands[near][1] - bands[near][0]) {
                bands[near][0] = min(bands[near][0], a)  // dots and marks of the closest line
                bands[near][1] = max(bands[near][1], b)
            } else if Double(b - a) >= 0.25 * Double(tallest) {  // a line of smaller print
                lines.append([a, b])
            }
        }
        bands += lines
        bands = stableSorted(bands) { $0[0] * 1_000_000 + $0[1] }
        let full = bands.filter { !(($0[0] == 0 || $0[1] == h) && Double($0[1] - $0[0]) < 0.75 * Double(tallest)) }
        return full.isEmpty ? bands : full
    }

    /// Share of the ink inside the boxes.
    static func inkIn(_ boxes: [Box], _ ink: Mask) -> Double {
        var inside = Mask(height: ink.height, width: ink.width)
        for b in boxes {
            let y0 = Int(max(0, b.y0))
            let y1 = min(ink.height, Int(b.y1.rounded(.up)))
            let x0 = Int(max(0, b.x0))
            let x1 = min(ink.width, Int(b.x1.rounded(.up)))
            if y0 >= y1 || x0 >= x1 { continue }
            for y in y0..<y1 { for x in x0..<x1 { inside[y, x] = true } }
        }
        let total = ink.count()
        if total == 0 { return 0 }
        var both = 0
        for i in ink.data.indices where ink.data[i] && inside.data[i] { both += 1 }
        return Double(both) / Double(total)
    }

    /// Line boxes -> row ranges [top, bottom): boxes that overlap by half their height are one row; rows less than 0.4
    /// of the tallest (specks, marks) are dropped; neighbouring rows are cut halfway between them (the finder's boxes
    /// of touching lines overlap) and trimmed to their ink. A cut-off piece of another line at the top or bottom edge
    /// is dropped, as in `textBands`.
    static func finderRows(_ boxes: [Box], _ ink: Mask) -> [[Int]] {
        let h = ink.height
        var rows: [[Double]] = []
        for b in stableSorted(boxes, by: { $0.y0 - $0.y1 }) {  // tallest first: specks and marks join the line they sit on
            if let r = rows.firstIndex(where: { min($0[1], b.y1) - max($0[0], b.y0) >= 0.5 * min($0[1] - $0[0], b.y1 - b.y0) }) {
                rows[r][0] = min(rows[r][0], b.y0)
                rows[r][1] = max(rows[r][1], b.y1)
            } else {
                rows.append([b.y0, b.y1])
            }
        }
        if rows.isEmpty { return [] }
        let tallest = rows.map { $0[1] - $0[0] }.max()!
        rows = rows.filter { $0[1] - $0[0] >= 0.4 * tallest }  // a speck or a mark is not a line
        rows = stableSorted(rows) { $0 }
        let kept = rows.filter { !(($0[0] <= 1 || $0[1] >= Double(h - 1)) && $0[1] - $0[0] < 0.75 * tallest) }
        if !kept.isEmpty { rows = kept }
        var cuts = [0]
        for k in 0..<(rows.count - 1) { cuts.append(pyRound((rows[k][1] + rows[k + 1][0]) / 2)) }
        cuts.append(h)
        var out: [[Int]] = []
        for (k, r) in rows.enumerated() {
            let margin = 0.15 * (r[1] - r[0])  // dots and marks just outside the box, not a neighbour's cut-off piece
            let top = max(cuts[k], Int(r[0] - margin))
            let bottom = min(cuts[k + 1], Int((r[1] + margin).rounded(.up)))
            let lo = max(0, top), hi = min(h, bottom)
            if lo >= hi { continue }
            let has = (lo..<hi).filter { ink.rowCount($0) > 0 }
            if let first = has.first, let last = has.last { out.append([first, last + 1]) }
        }
        return out
    }
}

/// A stable sort by a comparable key (Swift's `sorted` is not guaranteed stable; Python's and Kotlin's are).
func stableSorted<T, K: Comparable>(_ items: [T], by key: (T) -> K) -> [T] {
    items.enumerated().map { ($0.offset, key($0.element), $0.element) }
        .sorted { $0.1 != $1.1 ? $0.1 < $1.1 : $0.0 < $1.0 }.map(\.2)
}

func stableSorted<T>(_ items: [T], by key: (T) -> [Double]) -> [T] {
    items.enumerated().map { ($0.offset, key($0.element), $0.element) }
        .sorted { $0.1 != $1.1 ? $0.1.lexicographicallyPrecedes($1.1) : $0.0 < $1.0 }.map(\.2)
}

/// Image preparation for the line reader, step for step as in ketab-ocr's `ocr.py` (same constants, same OpenCV
/// operations, numpy's float32 arithmetic and truncating casts), so the model sees the same pixels as in Python.
public enum Preprocess {
    static let maxWidth = 1600  // longer lines are squeezed to this width
    static let uneven = 40.0  // paper brightness range that counts as uneven lighting
    static let inkLevel = 0.5  // ink is darker than this point between the darkest ink and the paper
    static let grow = 0.3  // how far (in line heights) stroke edges may widen the box
    static let faint = 100.0  // ink-to-paper range below which print counts as faint
    static let finderInk = 0.6  // the finder's lines are used only when they hold this much of the ink

    /// The paper without the text: a wide closing (strokes are thinner than a third of the image) and a blur.
    static func paper(_ gray: Gray) -> Gray {
        let k = max(3, (min(gray.height, gray.width) / 3) | 1)
        return gray.closeEllipse(k).boxBlur(k)
    }

    static func lowHigh(_ pixels: [UInt8]) -> (Double, Double) {
        let hist = histogram(pixels)
        return (percentile(hist, pixels.count, 1), percentile(hist, pixels.count, 99))
    }

    static func stretch(_ pixels: [UInt8]) -> [UInt8] {
        let (lo, hi) = lowHigh(pixels)
        if hi - lo < 25 { return pixels }
        let loF = Float(lo)
        let scale = Float(255.0 / (hi - lo))
        return pixels.map { UInt8(Int(min(max((Float($0) - loF) * scale, 0), 255))) }
    }

    static func isDark(_ pixels: [UInt8]) -> Bool {
        let (lo, hi) = lowHigh(pixels)
        if hi - lo < 25 { return false }
        let mid = (lo + hi) / 2
        return Double(pixels.filter { Double($0) > mid }.count) / Double(pixels.count) < 0.5  // light text on dark
    }

    /// Dark text on light paper: light text on a dark background is inverted, uneven paper evened out, faint print
    /// stretched. `gentle` (the image the model reads) evens out and stretches only when the paper is uneven or the
    /// print faint; otherwise (the image used to find the lines) always does both.
    public static func normalizeContrast(_ gray: Gray, gentle: Bool = false) -> Gray {
        min(gray.height, gray.width) < 4 ? gray : finishContrast(prepareContrast(gray), gentle: gentle)
    }

    /// The part of `normalizeContrast` both variants share (the costly paper estimate), computed once.
    struct Prepared {
        let h: Int, w: Int
        let px: [UInt8]
        let paper: [UInt8]?
    }

    static func prepareContrast(_ gray: Gray) -> Prepared {
        var px = gray.pixels
        if isDark(px) { px = px.map { 255 - $0 } }
        let paperPx = min(gray.height, gray.width) >= 8 ? paper(Gray(width: gray.width, height: gray.height, pixels: px)).pixels : nil
        return Prepared(h: gray.height, w: gray.width, px: px, paper: paperPx)
    }

    static func finishContrast(_ p: Prepared, gentle: Bool) -> Gray {
        var px = p.px
        if let paperPx = p.paper {
            let hist = histogram(paperPx)
            let pLo = percentile(hist, paperPx.count, 5)
            let pHi = percentile(hist, paperPx.count, 95)
            if !gentle || pHi - pLo > uneven {
                let src = px
                for i in px.indices {
                    let flat = Float(src[i]) / Float(max(Int(paperPx[i]), 1)) * 255
                    px[i] = UInt8(Int(min(max(flat, 0), 255)))
                }
            }
        }
        let (lo, hi) = lowHigh(px)
        if !gentle || hi - lo < faint { px = stretch(px) }
        return Gray(width: p.w, height: p.h, pixels: px)
    }

    /// The parts of `mask` connected to a seed pixel; falls back to `seeds` when that would flood the image.
    static func joined(_ mask: Mask, _ seeds: Mask) -> Mask {
        let (labels, n) = mask.components()
        if n <= 1 { return seeds }
        var keep = [Bool](repeating: false, count: n)
        for i in labels.indices where seeds.data[i] && mask.data[i] { keep[Int(labels[i])] = true }
        keep[0] = false
        let out = Mask(height: mask.height, width: mask.width, data: labels.indices.map { keep[Int(labels[$0])] || seeds.data[$0] })
        let outCount = out.count()
        if Double(outCount) / Double(labels.count) > 0.3 && outCount > 3 * max(1, seeds.count()) { return seeds }
        return out
    }

    /// Cut each text line out of an image the way the training lines were cut (margins of about a fifth of the line
    /// height), after `normalizeContrast`. With `split = false` only the tallest line is kept.
    ///
    /// `finder` (image -> line boxes): lines whose ink touches leave no blank row between them; when the finder sees
    /// more lines than the blank rows show (and its boxes hold most of the ink), its lines are used.
    public static func lineCrops(_ gray: Gray, split: Bool = true, finder: ((Gray) throws -> [Box])? = nil) throws -> [Gray] {
        try lineCropsWithBoxes(gray, split: split, finder: finder).map(\.0)
    }

    /// `lineCrops` with where each crop lies in `gray`.
    public static func lineCropsWithBoxes(_ gray: Gray, split: Bool = true,
                                          finder: ((Gray) throws -> [Box])? = nil) throws -> [(Gray, PixelRect)] {
        let whole = PixelRect(x: 0, y: 0, width: gray.width, height: gray.height)
        let prepared = min(gray.height, gray.width) < 4 ? nil : prepareContrast(gray)
        let g = prepared.map { finishContrast($0, gentle: false) } ?? gray
        let read = prepared.map { finishContrast($0, gentle: true) } ?? gray
        let height = g.height
        let width = g.width
        let gPx = g.pixels
        if min(height, width) < 4 || Int(gPx.max()!) - Int(gPx.min()!) < 25 { return [(read, whole)] }
        let blurred = g.median3()
        let otsu = blurred.otsu()
        let bPx = blurred.pixels
        let lo = Double(bPx.min()!)  // the darkest ink, even when it is a tiny part
        let hi = percentile(histogram(bPx), bPx.count, 99)
        let strict = min(otsu, lo + inkLevel * (hi - lo))
        let loose = min(otsu, lo + 0.8 * (hi - lo))
        var ink = Mask(height: height, width: width, data: bPx.map { Double($0) <= strict })  // the core of the strokes
        // the blur also removes strokes one pixel wide: take back those joined to a stroke it kept
        ink = joined(Mask(height: height, width: width, data: gPx.map { Double($0) <= strict }), ink)
        let soft = joined(Mask(height: height, width: width, data: gPx.map { Double($0) <= loose }), ink)  // edges, light marks
        var bands = Lines.textBands(ink)
        if let finder, split {
            let boxes = try finder(g)
            let rows = Lines.finderRows(boxes, ink)
            if rows.count > bands.count && Lines.inkIn(boxes, ink) >= finderInk { bands = rows }
        }
        if bands.isEmpty { return [(read, whole)] }
        if !split || bands.count == 1 {
            // maxBy keeps the first of equal maxima
            var best = bands[0]
            for b in bands.dropFirst() where b[1] - b[0] > best[1] - best[0] { best = b }
            bands = [best]
        }
        var crops: [(Gray, PixelRect)] = []
        for (i, band) in bands.enumerated() {
            let (top, bottom) = (band[0], band[1])
            let cols = (0..<width).filter { ink.columnAny($0, top, bottom) }
            guard let firstCol = cols.first, let lastCol = cols.last else { continue }
            var th = bottom - top
            let up = i > 0 ? floorDiv(bands[i - 1][1] + top, 2) : 0
            let down = i + 1 < bands.count ? floorDiv(bottom + bands[i + 1][0], 2) : height
            let growBy = max(1, pyRound(grow * Double(th)))
            var left = firstCol
            var right = lastCol + 1
            let need = max(1.0, 0.003 * Double(right - left))
            var t = top
            var b = bottom
            while t > max(up, top - growBy) && Double(soft.rowCount(t - 1, left, right)) >= need { t -= 1 }
            while b < min(down, bottom + growBy) && Double(soft.rowCount(b, left, right)) >= need { b += 1 }
            while left > max(0, firstCol - growBy) && soft.columnAny(left - 1, t, b) { left -= 1 }
            while right < min(width, lastCol + 1 + growBy) && soft.columnAny(right, t, b) { right += 1 }
            th = b - t
            let pv = max(2, pyRound(0.2 * Double(th)))
            let ph = max(2, pyRound(0.4 * Double(th)))
            let y0 = max(up, t - pv)
            let y1 = min(down, b + pv)
            let x0 = max(0, left - ph)
            let x1 = min(width, right + ph)
            crops.append((read.crop(x0: x0, y0: y0, x1: x1, y1: y1), PixelRect(x: x0, y: y0, width: x1 - x0, height: y1 - y0)))
        }
        return crops.isEmpty ? [(read, whole)] : crops
    }

    /// Scale a crop to the model's line height: ink is 1, paper is 0. Returns the pixels row-major and the width.
    public static func scaleToHeight(_ gray: Gray, lineHeight: Int) -> ([Float], Int) {
        let newWidth = max(8, min(maxWidth, pyRound(Double(gray.width) * Double(lineHeight) / Double(gray.height))))
        let resized = gray.resized(width: newWidth, height: lineHeight, .area)
        return (resized.pixels.map { 1 - Float($0) / 255 }, newWidth)
    }
}
