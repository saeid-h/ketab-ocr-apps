// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/rules.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the C# port in apps/windows); the rules-only path (no layout
// detector) is left out, the app always has the detector. See NOTICE in the repository root.
import Foundation

/// Page layout rules on top of the found lines: split two-page spreads, give each line a role, order the lines, mark
/// paragraph starts and couplets. Right-to-left throughout: columns right to left, a spread's right page first, a
/// couplet's right half first. The layout detector's regions arrive as per-line role hints and win where they exist.
enum Rules {
    static let hinted: Set<Role> = [.heading, .header, .footnote, .caption, .table, .figureText, .code]
    static let flowing: Set<Role> = [.body, .heading, .poetry, .caption, .code]
    static let digitsOnly = Rx.full("^[\\s\\-\u{2013}\u{2014}()\\[\\]۰-۹٠-٩0-9.:/]+$")
    static let leaderNumber = Rx.full("^[\\s.\u{2026}\u{00B7}ـ_\\-]*[0-9۰-۹٠-٩]{1,4}[\\s.\u{2026}\u{00B7}ـ_\\-]*$")  // "۴۳......"
    static let leader = Rx.full("^[\\s.\u{2026}\u{00B7}ـ_\\-]*$")
    static let persianLetter = Rx("[ء-يپچژکگیۀ]")
    static let foldMap: [Unicode.Scalar: Unicode.Scalar] = ["ي": "ی", "ى": "ی", "ك": "ک", "ة": "ه", "ۀ": "ه", "أ": "ا", "إ": "ا", "آ": "ا"]
    static let noteNumber = Rx("^\(Geo.nw){0,2}([0-9۰-۹٠-٩]{1,3})\\s*[.)\\-:]|^[^.:]{1,40}\\.\\s*([0-9۰-۹٠-٩]{1,3})\\s*:")

    final class Layout {
        var order: [Int] = []
        var roles: [Int: Role] = [:]
        var starts: Set<Int> = []
        var pairs: [IntPair] = []  // couplets: (right half, left half)
        var entries: [IntPair] = []  // contents rows: (title, page number)
        var spread = false
    }

    /// `hints`: per-line roles from the layout detector; `figures`: picture boxes, which narrow the lines beside them.
    static func run(_ boxes: [[Double]], _ texts: [String], _ width: Double, _ height: Double, _ hints: [Int: Role],
                    _ figures: [[Double]]) -> Layout {
        let out = Layout()
        if boxes.isEmpty { return out }
        let hm = Geo.lineHeight(boxes)
        let spread = splitSpread(boxes, width, height)
        out.spread = spread != nil
        let parts = spread.map { [$0.right, $0.left] } ?? [Array(boxes.indices)]
        for ids in parts {
            let part = pageLayout(ids, boxes, texts, hm, hints, figures)
            out.order += part.order
            for (k, v) in part.roles { out.roles[k] = v }
            out.starts.formUnion(part.starts)
            out.pairs += part.pairs
            out.entries += part.entries
        }
        return out
    }

    /// A landscape scan of two pages: the widest empty vertical band near the middle.
    static func splitSpread(_ boxes: [[Double]], _ width: Double, _ height: Double) -> (right: [Int], left: [Int])? {
        if width < 1.1 * height || boxes.count < 6 { return nil }
        var cover = [Int](repeating: 0, count: Int(width) + 1)
        let cy = boxes.map { ($0[1] + $0[3]) / 2 }
        let yLo = Geo.percentile(cy, 5)
        let yHi = Geo.percentile(cy, 95)
        for (k, b) in boxes.enumerated() {
            let c = cy[k]
            // only body lines count: a line spanning both pages would be a merge error, margins say nothing of the gutter
            if b[2] - b[0] < 0.6 * width && yLo <= c && c <= yHi {
                var x = Int(b[0])
                while x <= min(Int(b[2]), cover.count - 1) { cover[x] += 1; x += 1 }
            }
        }
        let allowed = max(1, Int(0.04 * Double(boxes.count)))  // a speck or a stray mark may cross the gutter
        var bestRun = 0
        var gutter: Int? = nil
        var run = 0
        var x = Int(0.35 * width)
        while x < Int(0.65 * width) {
            run = cover[x] <= allowed ? run + 1 : 0
            if run > bestRun {
                bestRun = run
                gutter = x - run / 2
            }
            x += 1
        }
        guard let g = gutter, Double(bestRun) >= 0.01 * width else { return nil }
        let right = boxes.indices.filter { (boxes[$0][0] + boxes[$0][2]) / 2 >= Double(g) }
        let left = boxes.indices.filter { (boxes[$0][0] + boxes[$0][2]) / 2 < Double(g) }
        return (right, left)
    }

    /// Do these side-by-side rows rhyme like Persian verse? nil when there is too little text to judge.
    static func isVerse(_ pairs: [IntPair], _ texts: [String]) -> Bool? {
        let both = pairs.compactMap { p -> (String, String)? in
            guard let a = ending(texts[p.a], 1), let b = ending(texts[p.b], 1) else { return nil }
            return (a, b)
        }
        if both.count < 3 { return nil }
        if Double(both.filter { $0.0 == $0.1 }.count) >= 0.5 * Double(both.count) { return true }  // masnavi: each couplet rhymes
        let ends = pairs.compactMap { ending(texts[$0.b], 2) }
        // ghazal: one rhyme throughout
        guard ends.count >= 4 else { return false }
        let most = Dictionary(grouping: ends, by: { $0 }).values.map(\.count).max()!
        return Double(most) >= 0.6 * Double(ends.count)
    }

    /// Lines grouped into rows (centres within half a line height), top to bottom.
    static func rows(_ ids: [Int], _ boxes: [[Double]], _ hm: Double) -> [[Int]] {
        var out: [(cy: Double, ids: [Int])] = []
        for i in ids.sortedBy({ (boxes[$0][1] + boxes[$0][3]) / 2 }) {
            let cy = (boxes[i][1] + boxes[i][3]) / 2
            if let last = out.last, abs(cy - last.cy) < 0.5 * hm { out[out.count - 1].ids.append(i) } else { out.append((cy, [i])) }
        }
        return out.map(\.ids)
    }

    /// Lines grouped into columns by horizontal overlap, right to left.
    static func columns(_ ids: [Int], _ boxes: [[Double]], _ hm: Double) -> [[Int]] {
        var groups: [(x1: Double, ids: [Int])] = []
        for i in ids.sortedBy({ boxes[$0][0] }) {
            if let last = groups.last, boxes[i][0] <= last.x1 - 0.4 * hm {
                groups[groups.count - 1].ids.append(i)
                groups[groups.count - 1].x1 = max(last.x1, boxes[i][2])
            } else {
                groups.append((boxes[i][2], [i]))
            }
        }
        return groups.sortedBy { -$0.x1 }.map(\.ids)
    }

    /// Per code point (a Swift Character would join a letter and its vowel mark).
    static func fold(_ text: String) -> String {
        var v = String.UnicodeScalarView()
        for c in text.unicodeScalars { v.append(foldMap[c] ?? c) }
        return String(v)
    }

    static func ending(_ text: String, _ n: Int) -> String? {
        let letters = Array(persianLetter.matches(fold(text)).joined().unicodeScalars)
        if letters.count < n { return nil }
        var v = String.UnicodeScalarView()
        v.append(contentsOf: letters.suffix(n))
        return String(v)
    }

    /// Rows of exactly two boxes with a gap between them, the gaps lined up over >= 2 rows -> (right, left).
    static func coupletRows(_ ids: [Int], _ boxes: [[Double]], _ hm: Double) -> [IntPair] {
        var candidates: [(a: Int, b: Int, gap: Double)] = []
        for row in rows(ids, boxes, hm) where row.count == 2 {
            let sorted = row.sortedBy { -boxes[$0][2] }
            let (a, b) = (sorted[0], sorted[1])
            if boxes[a][0] - boxes[b][2] > 0.8 * hm { candidates.append((a, b, (boxes[a][0] + boxes[b][2]) / 2)) }
        }
        if candidates.count < 2 { return [] }
        let mid = Geo.median(candidates.map(\.gap))
        let span = candidates.map { boxes[$0.a][2] }.max()! - candidates.map { boxes[$0.b][0] }.min()!
        return candidates.filter { abs($0.gap - mid) < 0.08 * span }.map { IntPair($0.a, $0.b) }
    }

    /// Rows of a contents page: a title on the right, its page number on the left (>= 3 rows).
    static func contentsRows(_ ids: [Int], _ boxes: [[Double]], _ texts: [String], _ hm: Double) -> [IntPair] {
        var found: [IntPair] = []
        for row in rows(ids, boxes, hm) {
            let r = row.sortedBy { -boxes[$0][2] }.filter { !leader.isMatch(texts[$0]) }
            if r.count != 2 { continue }
            let (title, number) = (r[0], r[1])
            if leaderNumber.isMatch(texts[number]) && persianLetter.count(texts[title]) >= 2 { found.append(IntPair(title, number)) }
        }
        return found.count >= 3 ? found : []
    }

    static func pageLayout(_ ids: [Int], _ boxes: [[Double]], _ texts: [String], _ hm: Double, _ hints: [Int: Role],
                           _ figures: [[Double]]) -> Layout {
        let out = Layout()
        if ids.isEmpty { return out }
        let top = ids.map { boxes[$0][1] }.min()!
        let bottom = ids.map { boxes[$0][3] }.max()!
        let span = max(1, bottom - top)
        let byY = ids.sortedBy { boxes[$0][1] }

        // contents rows: the title and its page number are one entry, read together
        out.entries = contentsRows(ids, boxes, texts, hm)
        for e in out.entries {
            out.roles[e.a] = .body
            out.roles[e.b] = .body
            out.starts.insert(e.a)
        }

        // page numbers: digits only, at the top or bottom edge of the text area
        for i in ids where out.roles[i] == nil {
            let t = texts[i].trimmed
            let atEdge = boxes[i][1] - top < 0.06 * span || bottom - boxes[i][3] < 0.06 * span
            if atEdge && ((t.len > 0 && digitsOnly.isMatch(t) && t.len <= 6) || (t.len == 0 && boxes[i][2] - boxes[i][0] < 2.5 * hm)) {
                out.roles[i] = .pageNumber
            }
        }

        // the detector's roles win over the rules below
        for (k, i) in byY.enumerated() {
            guard let hint = hints[i], hinted.contains(hint), out.roles[i] == nil else { continue }
            out.roles[i] = hint
            let prev: Int? = k > 0 ? byY[k - 1] : nil
            let opensBlock = prev == nil || out.roles[prev!] != hint || boxes[i][1] - boxes[prev!][3] > 0.8 * hm
            // a program line stands on its own; a heading, note or caption starts where its block starts
            if hint == .code || ([.heading, .footnote, .caption].contains(hint) && opensBlock) { out.starts.insert(i) }
        }
        var rest = byY.filter { out.roles[$0] == nil }

        // couplets: rows of two that rhyme
        var pairs = coupletRows(rest, boxes, hm)
        if isVerse(pairs, texts) == false { pairs = [] }
        for p in pairs {
            out.roles[p.a] = .poetry
            out.roles[p.b] = .poetry
            out.starts.insert(p.a)
        }
        out.pairs = pairs
        rest = rest.filter { out.roles[$0] == nil }

        for col in columns(rest, boxes, hm) { columnRoles(col, boxes, out, hm, figures) }

        out.order += order(ids, boxes, texts, out.roles, pairs + out.entries, hm)
        return out
    }

    /// Body and paragraph starts in one column.
    static func columnRoles(_ col: [Int], _ boxes: [[Double]], _ out: Layout, _ hm: Double, _ figures: [[Double]]) {
        let x0 = Geo.percentile(col.map { boxes[$0][0] }, 10)
        let x1 = Geo.percentile(col.map { boxes[$0][2] }, 90)
        let width = max(1, x1 - x0)
        let (left, right) = textEdges(col, boxes, figures, x0, x1, hm)
        let ys = col.sortedBy { boxes[$0][1] }
        for i in col where out.roles[i] == nil { out.roles[i] = .body }
        // a paragraph starts after a short line, or with an indented first line (measured from the edges of the text
        // beside it: a picture in the column narrows the lines next to it, which are neither short nor indented)
        let body = ys.filter { out.roles[$0] == .body }
        var k = 0
        while k + 1 < body.count {
            let (p, i) = (body[k], body[k + 1])
            let shortBy = right[i]! - boxes[i][2]
            if (0.8 * hm < shortBy && shortBy < 0.5 * width) || boxes[p][0] - left[p]! > 2.0 * hm { out.starts.insert(i) }
            k += 1
        }
        if let first = body.first {
            let k = ys.firstIndex(of: first)!
            let shortBy = right[first]! - boxes[first][2]
            if (k > 0 && out.roles[ys[k - 1]] == .heading) || (0.8 * hm < shortBy && shortBy < 0.5 * width) { out.starts.insert(first) }
        }
    }

    /// Left and right text edges of each line: the column's, or for lines beside a picture, the text's.
    static func textEdges(_ col: [Int], _ boxes: [[Double]], _ figures: [[Double]], _ x0: Double, _ x1: Double,
                          _ hm: Double) -> ([Int: Double], [Int: Double]) {
        var left = Dictionary(uniqueKeysWithValues: col.map { ($0, x0) })
        var right = Dictionary(uniqueKeysWithValues: col.map { ($0, x1) })
        for f in figures {
            let beside = col.filter { boxes[$0][1] < f[3] && boxes[$0][3] > f[1] }
            let onLeft = beside.filter { f[2] <= boxes[$0][0] + 0.5 * hm }  // picture to the left of the line
            let onRight = beside.filter { f[0] >= boxes[$0][2] - 0.5 * hm }
            if onLeft.count >= 2 {
                let edge = Geo.percentile(onLeft.map { boxes[$0][0] }, 10)
                for i in onLeft { left[i] = max(left[i]!, edge) }
            }
            if onRight.count >= 2 {
                let edge = Geo.percentile(onRight.map { boxes[$0][2] }, 90)
                for i in onRight { right[i] = min(right[i]!, edge) }
            }
        }
        return (left, right)
    }

    /// Numbered notes follow their numbers; kept as they are unless every note is numbered.
    static func byNoteNumber(_ notes: [Int], _ texts: [String]) -> [Int] {
        var groups: [(number: Int, ids: [Int])] = []
        for i in notes {
            if let m = noteNumber.atStart(texts[i]) {
                let number = m[1] ?? m[2]!
                groups.append((Int(Geo.toAscii(number))!, [i]))
            } else if !groups.isEmpty {
                groups[groups.count - 1].ids.append(i)
            } else {
                return notes
            }
        }
        if groups.count < 2 { return notes }
        return groups.sortedBy(\.number).flatMap(\.ids)
    }

    static let minColumnRows = 3  // rows of two lines that show where a gutter runs
    static let columnRows = 6  // rows side by side that are two columns of running text, not couplets or labels
    static let fullWidth = 0.7  // running text: the median line fills this share of its column's width

    private static func latin(_ text: String) -> Int {
        text.unicodeScalars.filter { ("A"..."Z").contains($0) || ("a"..."z").contains($0) }.count
    }

    /// More Persian or Arabic letters than Latin ones: a line read right to left.
    static func isRtl(_ text: String) -> Bool {
        text.unicodeScalars.filter { (0x0600...0x06FF).contains($0.value) }.count > latin(text)
    }

    /// A column's lines in reading order. Rows of two lines show where a gutter runs; rows with a line across it (a
    /// spanning title, a masthead) cut the column into segments. A segment of `columnRows` or more rows with running
    /// text on both sides is two columns that `columns` joined because of the spanning lines: right column top to
    /// bottom, then the left one. Everything else (a couplet or two in prose, a label table, a label beside a formula)
    /// goes row by row, each row right to left unless it is code or Latin with no Persian line.
    static func inRows(_ col: [Int], _ boxes: [[Double]], _ texts: [String], _ roles: [Int: Role], _ hm: Double) -> [Int] {
        let rs = rows(col, boxes, hm)
        func ltr(_ ids: [Int]) -> Bool {
            ids.contains { roles[$0] == .code }
                || (!ids.contains { isRtl(texts[$0]) } && ids.contains { latin(texts[$0]) > 0 })
        }
        func byRows(_ part: [[Int]]) -> [Int] {
            part.flatMap { row -> [Int] in
                let left = ltr(row)
                return row.sortedBy { left ? boxes[$0][0] : -boxes[$0][2] }
            }
        }
        var gaps: [Double] = []
        for row in rs where row.count == 2 {
            let s = row.sortedBy { -boxes[$0][2] }
            if boxes[s[1]][2] < boxes[s[0]][0] { gaps.append((boxes[s[1]][2] + boxes[s[0]][0]) / 2) }
        }
        if gaps.count < minColumnRows { return byRows(rs) }
        let x = Geo.percentile(gaps, 50)
        // running text: most lines as wide as their column (labels are ragged)
        func full(_ side: [Int]) -> Bool {
            if side.isEmpty { return false }
            let w = side.map { boxes[$0][2] - boxes[$0][0] }.sorted()
            return w[w.count / 2] >= fullWidth * (side.map { boxes[$0][2] }.max()! - side.map { boxes[$0][0] }.min()!)
        }
        var out: [Int] = []
        var seg: [[Int]] = []
        func flush() {
            let both = seg.filter { row in row.contains { boxes[$0][2] <= x } && row.contains { boxes[$0][0] >= x } }.count
            let ids = seg.flatMap { $0 }
            let right = ids.filter { boxes[$0][0] >= x }
            let left = ids.filter { boxes[$0][2] <= x }
            if both >= columnRows && ids.count < col.count && full(right) && full(left) {
                let (first, second) = ltr(ids) ? (left, right) : (right, left)
                out += inRows(first, boxes, texts, roles, hm) + inRows(second, boxes, texts, roles, hm)
            } else {
                out += byRows(seg)
            }
            seg.removeAll()
        }
        for row in rs {
            if row.contains(where: { boxes[$0][0] < x && x < boxes[$0][2] }) {
                flush()
                out += byRows([row])
            } else {
                seg.append(row)
            }
        }
        flush()
        return out
    }

    /// Header, columns right to left (a pair's second line right after the first), tables and figure text as blocks
    /// where they start, footnotes, page numbers last.
    static func order(_ ids: [Int], _ boxes: [[Double]], _ texts: [String], _ roles: [Int: Role], _ pairs: [IntPair],
                      _ hm: Double) -> [Int] {
        var leftOf: [Int: Int] = [:]
        for p in pairs { leftOf[p.a] = p.b }
        let seconds = Set(leftOf.values)
        let main = ids.filter { roles[$0].map(flowing.contains) == true && !seconds.contains($0) }
        var flow: [Int] = []
        for col in columns(main, boxes, hm) {
            for i in inRows(col, boxes, texts, roles, hm) {
                flow.append(i)
                if let second = leftOf[i] { flow.append(second) }
            }
        }
        for kind in [Role.table, .figureText] {
            let block = ids.filter { roles[$0] == kind }
            if block.isEmpty { continue }
            let seq = rows(block, boxes, hm).flatMap { $0.sortedBy { -boxes[$0][2] } }
            let y0 = block.map { boxes[$0][1] }.min()!
            let at = flow.firstIndex { boxes[$0][1] > y0 && roles[$0] != .caption } ?? flow.count
            flow.insert(contentsOf: seq, at: at)
        }
        let header = stableSorted(ids.filter { roles[$0] == .header }) { [boxes[$0][1], -boxes[$0][2]] }
        // notes set in two columns are read column by column, right column first
        let notes = byNoteNumber(
            columns(ids.filter { roles[$0] == .footnote }, boxes, hm).flatMap { $0.sortedBy { boxes[$0][1] } }, texts)
        let numbers = ids.filter { roles[$0] == .pageNumber }
        return header + flow + notes + numbers
    }
}
