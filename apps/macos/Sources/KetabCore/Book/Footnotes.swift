// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/footnotes.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the C# port in apps/windows). See NOTICE in the repository root.
import Foundation

/// Footnotes from the separator rule: the short horizontal line printed above a page's footnotes. A line becomes a
/// footnote when it lies wholly below the lowest rule that has text both above and below it, and it is no taller than
/// the body text; when most lines under the rule pass that test, the rest are footnotes too.
enum Footnotes {
    static let maxHeight = 0.92  // a footnote line is at most this tall, relative to the body text

    struct Rule { let x0: Int, x1: Int; let y: Double }

    /// Thin dark horizontal runs in the lower 60% of the page.
    static func separatorRules(_ gray: Gray, minFrac: Double = 0.08, maxFrac: Double = 0.5) -> [Rule] {
        let height = gray.height
        let width = gray.width
        let px = gray.pixels
        func dark(_ x: Int, _ y: Int) -> Bool { px[y * width + x] < 128 }
        func darkShare(_ y0: Int, _ y1: Int, _ x0: Int, _ x1: Int) -> Double {  // mean of dark[y0:y1, x0:x1]
            let ya = max(0, y0)
            let yb = min(height, y1)
            if yb <= ya || x1 <= x0 { return .nan }
            var n = 0
            for y in ya..<yb { for x in x0..<x1 where dark(x, y) { n += 1 } }
            return Double(n) / Double((yb - ya) * (x1 - x0))
        }
        var out: [Rule] = []
        var row = Int(Double(height) * 0.4)
        while row < height - 2 {
            let y = row
            var count = 0
            for x in 0..<width where dark(x, y) { count += 1 }
            if Double(count) >= minFrac * Double(width) {
                // the longest run of dark pixels in the row
                var x0 = 0, x1 = 0, xi = 0
                while xi < width {
                    if dark(xi, y) {
                        let s = xi
                        while xi < width && dark(xi, y) { xi += 1 }
                        if xi - s > x1 - x0 { x0 = s; x1 = xi }
                    } else {
                        xi += 1
                    }
                }
                if minFrac * Double(width) <= Double(x1 - x0) && Double(x1 - x0) <= maxFrac * Double(width) {
                    var thick = 1
                    while y + thick < height && darkShare(y + thick, y + thick + 1, x0, x1) > 0.8 { thick += 1 }
                    let above = y > 4 ? darkShare(max(0, y - 4), y - 1, x0, x1) : 0
                    let below = y + thick + 4 < height ? darkShare(y + thick + 1, y + thick + 4, x0, x1) : 0
                    // thin, with little ink just above and below: a rule, not a line of text; and free-standing, not
                    // the edge of a table or a frame (those meet vertical strokes at their ends)
                    if thick <= max(3, height / 400) && above < 0.15 && below < 0.15 &&
                        Double(max(stroke(gray, x0, y, thick), stroke(gray, x1 - 1, y, thick))) < 0.01 * Double(height) {
                        out.append(Rule(x0: x0, x1: x1, y: Double(y) + Double(thick) / 2))
                        row = y + thick + 2
                        continue
                    }
                }
            }
            row = y + 1
        }
        return out
    }

    /// Longest vertical dark run leaving the rule at column x (+-2 px), up or down.
    static func stroke(_ gray: Gray, _ x: Int, _ y: Int, _ thick: Int) -> Int {
        var best = 0
        for col in max(0, x - 2)..<min(gray.width, x + 3) {
            var up = 0
            while y - 1 - up >= 0 && gray[y - 1 - up, col] < 128 { up += 1 }
            var down = 0
            while y + thick + down < gray.height && gray[y + thick + down, col] < 128 { down += 1 }
            best = max(best, up, down)
        }
        return best
    }

    /// `regions`: table and picture boxes; a rule inside one is part of it, not a footnote separator.
    static func applySeparatorRule(_ roles: [Int: Role], _ boxes: [[Double]], _ gray: Gray, _ rules: [Rule],
                                   _ regions: [[Double]]) -> [Int: Role] {
        var out = roles
        if boxes.isEmpty { return out }
        let pad = 0.01 * Double(gray.height)
        let left = boxes.map { $0[0] }.min()!
        let right = boxes.map { $0[2] }.max()!
        let found = rules.filter { r in  // rules over these lines (one page of a spread), outside tables and pictures
            let cx = Double(r.x0 + r.x1) / 2
            return left - pad <= cx && cx <= right + pad &&
                !regions.contains { g in g[0] - pad <= cx && cx <= g[2] + pad && g[1] - pad <= r.y && r.y <= g[3] + pad }
        }
        if found.isEmpty { return out }
        let all = Array(boxes.indices)
        var heights = all.filter { roles[$0] == .body || roles[$0] == .poetry }.map { boxes[$0][3] - boxes[$0][1] }.sorted()
        if heights.isEmpty { heights = boxes.map { $0[3] - $0[1] }.sorted() }
        let bodyHeight = heights[heights.count / 2]
        var ruleY: Double? = nil
        for r in found.sortedBy({ -$0.y }) {
            let aboveIds = all.filter { boxes[$0][3] < r.y && [.body, .poetry, .heading].contains(roles[$0]) }
            let belowIds = all.filter { boxes[$0][1] > r.y }
            if !aboveIds.isEmpty && !belowIds.isEmpty && Double(belowIds.count) < 0.6 * Double(boxes.count) {
                ruleY = r.y
                break
            }
        }
        guard let y = ruleY else { return out }
        let below = all.filter { boxes[$0][1] > y }
        for i in below {
            let b = boxes[i]
            if let role = roles[i], [.body, .other, .heading, .caption].contains(role), b[3] - b[1] <= maxHeight * bodyHeight {
                out[i] = .footnote
            }
        }
        if Double(below.filter { out[$0] == .footnote }.count) >= 0.5 * Double(below.count) {
            for i in below where [.body, .other, .caption].contains(out[i]) { out[i] = .footnote }
        }
        return out
    }
}
