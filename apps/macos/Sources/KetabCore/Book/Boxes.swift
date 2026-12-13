// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/lines/boxes.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the C# port in apps/windows). See NOTICE in the repository root.
import Foundation

/// Line boxes on pages of couplets: halves cut apart, half-lines in pieces joined, specks between the halves dropped.
enum Boxes {
    static let wideHalf = 4.0  // a couplet half is at least this many line heights wide
    static let halfGap = 0.5  // and the blank between the halves at least this many line heights
    static let gutterRows = 4  // rows of couplets that make a gutter
    static let gutterCross = 0.1  // share of the lines that may cross the gutter
    static let coupletShare = 0.5  // share of the lines that are couplet halves
    static let joinGap = 2.5  // pieces of a half-line at most this many line heights apart are joined

    /// Two wide boxes side by side on one row (the halves of a couplet) that overlap a little are cut apart at the
    /// blank gap between them: the line finder sometimes stretches one half into the other, and the reader then reads
    /// the other half's last letters too.
    static func partOverlaps(_ boxes: [[Double]], _ gray: Gray) -> [[Double]] {
        if boxes.count < 2 { return boxes }
        let t = gray.otsu()
        var out = boxes
        for i in out.indices {
            for j in (i + 1)..<out.count {
                let (l, r) = out[i][0] <= out[j][0] ? (i, j) : (j, i)
                let (left, right) = (out[l], out[r])
                let (hl, hr) = (left[3] - left[1], right[3] - right[1])
                let h = min(hl, hr)
                if h <= 0 || h < 0.75 * max(hl, hr) || min(left[2] - left[0], right[2] - right[0]) < wideHalf * h { continue }
                var (y0, y1) = (Int(max(left[1], right[1])), Int(min(left[3], right[3])))
                if Double(y1 - y0) < 0.5 * h || left[2] <= right[0] || left[2] - right[0] > h { continue }
                var (x0, x1) = (Int(max(left[0], right[0] - 3 * h)), Int(min(right[2], left[2] + 3 * h)))
                (x0, x1, y0, y1) = (max(0, x0), min(gray.width, x1), max(0, y0), min(gray.height, y1))  // as numpy slices
                let cols = (0..<max(0, x1 - x0)).map { x in (y0..<y1).contains { y in Double(gray[y, x0 + x]) <= t } }
                guard let gap = widestBlank(cols), Double(gap.end - gap.start) >= halfGap * h else { continue }
                let (g0, g1) = (Double(x0 + gap.start), Double(x0 + gap.end))
                if g0 > right[0] || g1 < left[2] - h { continue }
                out[l][2] = min(left[2], max(g0 + 1, right[0]))
                out[r][0] = max(right[0], min(g1 - 1, out[l][2]))
            }
        }
        return out
    }

    /// On a page of couplets (a gutter with rows that rhyme across it), the pieces of one half-line are joined into one
    /// box, and specks inside the gutter are dropped. Pages without a gutter or rhyme stay as found.
    static func verseRows(_ boxes: [[Double]], _ texts: [String]) -> [[Double]] {
        guard let gutter = gutter(boxes), Rules.isVerse(gutter.rows, texts) == true else { return boxes }
        let (g0, g1) = (gutter.x0, gutter.x1)
        let h = Geo.lineHeight(boxes)
        func inGutter(_ b: [Double]) -> Bool { g0 <= (b[0] + b[2]) / 2 && (b[0] + b[2]) / 2 <= g1 && b[2] - b[0] < 1.5 * h }
        func side(_ b: [Double]) -> String? { b[0] >= g0 ? "right" : b[2] <= g1 ? "left" : nil }
        var out: [[Double]] = []
        let kept = boxes.filter { !inGutter($0) }.enumerated().sorted { ($0.element[2], $1.offset) > ($1.element[2], $0.offset) }
        for b in kept.map(\.element) {  // right to left, stable as Python's sorted
            if let k = out.firstIndex(where: { o in
                let sameRow = min(o[3], b[3]) - max(o[1], b[1]) >= 0.5 * min(o[3] - o[1], b[3] - b[1])
                let sameSide = side(b) != nil && side(b) == side(o)
                let near = o[0] - b[2] <= joinGap * h
                let ratio = (b[3] - b[1]) / max(1.0, o[3] - o[1])
                return sameRow && sameSide && near && ratio >= 0.6 && ratio <= 1.6
            }) {
                (out[k][0], out[k][1], out[k][3]) = (min(out[k][0], b[0]), min(out[k][1], b[1]), max(out[k][3], b[3]))
            } else {
                out.append(b)
            }
        }
        if out.count == boxes.count { return boxes }
        return out.enumerated().sorted { a, b in
            (a.element[1], -a.element[2], a.offset) < (b.element[1], -b.element[2], b.offset)
        }.map(\.element)
    }

    /// (x0, x1, rows) of the blank band between the halves of couplets: at least gutterRows rows with a wide box ending
    /// right of it and another starting left of it (rows: their (right, left) ids), couplets making up coupletShare of
    /// the lines, and hardly any box crossing the band. Nil when the page has no such band.
    static func gutter(_ boxes: [[Double]]) -> (x0: Double, x1: Double, rows: [IntPair])? {
        let h = Geo.lineHeight(boxes)
        let lines = Set(boxes.indices.filter { let b = boxes[$0]; return 0.6 * h <= b[3] - b[1] && b[3] - b[1] <= 1.8 * h && b[2] - b[0] >= h })
        if lines.count < 2 * gutterRows { return nil }
        let lo = lines.map { boxes[$0][0] }.min()!, hi = lines.map { boxes[$0][2] }.max()!
        let span = hi - lo
        let (start, end) = (Int(lo + 0.3 * span), Int(lo + 0.7 * span))
        if end <= start { return nil }
        let notBlank = (start..<end).map { x in
            Double(lines.filter { boxes[$0][0] <= Double(x) && Double(x) <= boxes[$0][2] }.count) > gutterCross * Double(lines.count)
        }
        guard let run = widestBlank(notBlank), Double(run.end - run.start) >= 0.3 * h else { return nil }
        let (g0, g1) = (Double(start + run.start), Double(start + run.end - 1))
        var pairs: [IntPair] = []
        for (i, b) in boxes.enumerated() {
            if !lines.contains(i) || b[0] < g1 { continue }
            let left = boxes.indices.filter { k in
                let c = boxes[k]
                return lines.contains(k) && c[2] <= g0 && min(b[3], c[3]) - max(b[1], c[1]) >= 0.5 * min(b[3] - b[1], c[3] - c[1])
            }
            guard var best = left.first else { continue }
            for k in left where boxes[k][2] > boxes[best][2] { best = k }  // the first of the widest, as Python's max
            if min(b[2] - b[0], boxes[best][2] - boxes[best][0]) >= wideHalf * h { pairs.append(IntPair(i, best)) }
        }
        if pairs.count < gutterRows || Double(2 * pairs.count) < coupletShare * Double(lines.count) { return nil }
        return (g0, g1, pairs)
    }

    /// (start, end) of the longest run of false in cols, nil when there is none.
    static func widestBlank(_ cols: [Bool]) -> (start: Int, end: Int)? {
        var best: (start: Int, end: Int)?
        var start: Int?
        for k in 0...cols.count {
            let v = k == cols.count || cols[k]
            if !v && start == nil {
                start = k
            } else if v, let s = start {
                if best == nil || k - s > best!.end - best!.start { best = (s, k) }
                start = nil
            }
        }
        return best
    }
}
