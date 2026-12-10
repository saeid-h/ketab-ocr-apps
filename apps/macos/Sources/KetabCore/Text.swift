// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py and bidi.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the Kotlin port in apps/android). See NOTICE in the repository root.
import Foundation

/// Python's `round()` (half to even) as an Int.
@inline(__always) func pyRound(_ v: Double) -> Int { Int(v.rounded(.toNearestOrEven)) }

/// Python's `a // b` for integers (rounds toward minus infinity).
@inline(__always) func floorDiv(_ a: Int, _ b: Int) -> Int { Int((Double(a) / Double(b)).rounded(.down)) }

func histogram(_ pixels: [UInt8]) -> [Int] {
    var hist = [Int](repeating: 0, count: 256)
    for p in pixels { hist[Int(p)] += 1 }
    return hist
}

/// numpy's default (linear) percentile of 8-bit values, from their histogram.
func percentile(_ hist: [Int], _ total: Int, _ q: Double) -> Double {
    let index = q / 100 * Double(total - 1)
    let lo = Int(index.rounded(.down))
    let hi = Int(index.rounded(.up))
    func valueAtRank(_ rank: Int) -> Double {
        var seen = 0
        for v in hist.indices {
            seen += hist[v]
            if seen > rank { return Double(v) }
        }
        return Double(hist.count - 1)
    }
    let a = valueAtRank(lo)
    let b = valueAtRank(hi)
    return a + (b - a) * (index - Double(lo))
}

/// (start, end) of each maximal stretch of items passing `test`.
func runs<T>(_ items: [T], _ test: (T) -> Bool) -> [(Int, Int)] {
    var out: [(Int, Int)] = []
    var start = -1
    for (k, item) in items.enumerated() {
        if test(item) {
            if start < 0 { start = k }
        } else if start >= 0 {
            out.append((start, k))
            start = -1
        }
    }
    if start >= 0 { out.append((start, items.count)) }
    return out
}

enum Ctc {
    /// Greedy CTC decoding (class 0 is the blank) of `frames` x `classes` log-probabilities starting at `offset` in
    /// `logprobs` -> the left-to-right string and each letter's peak probability.
    static func decode(_ logprobs: [Float], offset: Int, frames: Int, classes: Int, alphabet: [String]) -> (String, [Float]) {
        var chars = ""
        var confidences: [Float] = []
        var previous = 0
        for t in 0..<frames {
            let row = offset + t * classes
            var best = 0
            for c in 1..<classes where logprobs[row + c] > logprobs[row + best] { best = c }  // first maximum, as argmax
            let p = exp(logprobs[row + best])
            if best != 0 && best != previous {
                chars += alphabet[best - 1]
                confidences.append(p)
            } else if best != 0 {
                confidences[confidences.count - 1] = max(confidences[confidences.count - 1], p)
            }
            previous = best
        }
        return (chars, confidences)
    }
}

/// Reading order for mixed right-to-left / left-to-right text.
///
/// The model reads a line left to right, so its output is in visual order. `logicalFromVisual` turns that back into
/// the order the text is read and stored in (Unicode bidi, UAX #9). `visualLabel` does the opposite and is used to
/// check candidates. Works on code points, like Python strings.
public enum Bidi {
    typealias CP = UInt32

    static let mirror: [CP: CP] = {
        let pairs: [(Character, Character)] = [("(", ")"), ("[", "]"), ("{", "}"), ("<", ">"), ("«", "»"), ("‹", "›")]
        var m: [CP: CP] = [:]
        for (a, b) in pairs {
            m[a.unicodeScalars.first!.value] = b.unicodeScalars.first!.value
            m[b.unicodeScalars.first!.value] = a.unicodeScalars.first!.value
        }
        return m
    }()

    static let brackets: [CP: CP] = [0x28: 0x29, 0x5B: 0x5D, 0x7B: 0x7D]
    static let closers: Set<CP> = [0x29, 0x5D, 0x7D]

    static func mirrored(_ c: CP) -> CP { mirror[c] ?? c }

    /// The bidi class name Python's `unicodedata.bidirectional` gives ("ON" for unassigned code points).
    public static func bidiClass(_ cp: UInt32) -> String {
        let starts = BidiTable.starts
        var lo = 0
        var hi = starts.count - 1
        while lo < hi {  // the last run starting at or before cp
            let mid = (lo + hi + 1) / 2
            if starts[mid] <= cp { lo = mid } else { hi = mid - 1 }
        }
        return BidiTable.names[Int(BidiTable.kinds[lo])]
    }

    static func codePoints(_ s: String) -> [CP] { s.unicodeScalars.map(\.value) }

    static func string(_ cps: [CP]) -> String {
        var v = String.UnicodeScalarView()
        for c in cps { if let s = Unicode.Scalar(c) { v.append(s) } }
        return String(v)
    }

    /// Visual (left-to-right) string -> logical reading order.
    public static func logicalFromVisual(_ visual: String) -> String {
        let v = codePoints(visual)
        if !v.contains(where: { let b = bidiClass($0); return b == "R" || b == "AL" }) { return visual }
        let candidates = [islands(v, digitsJoin: true), reverseRuns(v), islands(v, digitsJoin: false)]
        for base in [1, 0] {  // right-to-left paragraph first, then left-to-right
            for candidate in candidates where visualLabel(candidate, base) == v { return string(candidate) }
        }
        return string(candidates[0])
    }

    /// Logical text -> the left-to-right order it is displayed in (base 1 = right-to-left paragraph).
    public static func visualLabel(_ text: String, base: Int = 1) -> String { string(visualLabel(codePoints(text), base)) }

    static func visualLabel(_ text: [CP], _ base: Int) -> [CP] {
        let levels = bidiLevels(text, base)
        return visualOrder(levels).map { levels[$0] % 2 != 0 ? mirrored(text[$0]) : text[$0] }
    }

    /// Embedding level per character, following the UAX #9 rules named in the comments.
    static func bidiLevels(_ text: [CP], _ base: Int = 1) -> [Int] {
        let n = text.count
        let types = text.map(bidiClass)
        let real = (0..<n).filter { types[$0] != "BN" }  // X9: boundary neutrals (e.g. ZWNJ) are skipped
        var t = real.map { types[$0] }
        let sos = base % 2 != 0 ? "R" : "L"
        let embedding = sos

        for k in t.indices where t[k] == "NSM" { t[k] = k > 0 ? t[k - 1] : sos }  // W1
        var last = sos
        for k in t.indices {  // W2
            let x = t[k]
            if x == "R" || x == "L" || x == "AL" { last = x } else if x == "EN" && last == "AL" { t[k] = "AN" }
        }
        for k in t.indices where t[k] == "AL" { t[k] = "R" }  // W3
        if t.count > 2 {
            for k in 1..<(t.count - 1) {  // W4
                if t[k] == "ES" && t[k - 1] == "EN" && t[k + 1] == "EN" {
                    t[k] = "EN"
                } else if t[k] == "CS" && t[k - 1] == t[k + 1] && (t[k - 1] == "EN" || t[k - 1] == "AN") {
                    t[k] = t[k - 1]
                }
            }
        }
        for (start, end) in runs(t, { $0 == "ET" }) {  // W5
            if (start > 0 && t[start - 1] == "EN") || (end < t.count && t[end] == "EN") {
                for k in start..<end { t[k] = "EN" }
            }
        }
        for k in t.indices where t[k] == "ES" || t[k] == "ET" || t[k] == "CS" { t[k] = "ON" }  // W6
        last = sos
        for k in t.indices {  // W7
            let x = t[k]
            if x == "R" || x == "L" { last = x } else if x == "EN" && last == "L" { t[k] = "L" }
        }

        // N0: a bracket pair takes the direction of the text inside it
        let chars = real.map { text[$0] }
        for (open, close) in bracketPairs(chars, t).sorted(by: { $0.0 != $1.0 ? $0.0 < $1.0 : $0.1 < $1.1 }) {
            let inside = Set(((open + 1)..<close).compactMap { strong(t[$0]) })
            if inside.isEmpty { continue }
            let direction = inside.contains(embedding)
                ? embedding : (stride(from: open - 1, through: 0, by: -1).lazy.compactMap { strong(t[$0]) }.first ?? sos)
            t[open] = direction
            t[close] = direction
        }

        for (start, end) in runs(t, { $0 == "B" || $0 == "S" || $0 == "WS" || $0 == "ON" }) {  // N1, N2
            let before = start > 0 ? asStrong(t[start - 1]) : sos
            let after = end < t.count ? asStrong(t[end]) : sos
            let value = before == after ? before : embedding
            for k in start..<end { t[k] = value }
        }

        let resolved = t.map { x -> Int in  // I1, I2
            if base % 2 == 0 { return base + (x == "R" ? 1 : (x == "AN" || x == "EN") ? 2 : 0) }
            return base + ((x == "L" || x == "EN" || x == "AN") ? 1 : 0)
        }
        var levels = [Int](repeating: base, count: n)
        for (k, i) in real.enumerated() { levels[i] = resolved[k] }
        for i in 0..<n where types[i] == "BN" {  // boundary neutrals take their neighbour's level
            levels[i] = i > 0 ? levels[i - 1] : (i + 1 < n ? levels[i + 1] : base)
        }
        var i = n - 1
        while i >= 0 && (types[i] == "WS" || types[i] == "BN") {  // L1: trailing white space goes to the base level
            levels[i] = base
            i -= 1
        }
        return levels
    }

    /// L2: character indices in left-to-right display order.
    static func visualOrder(_ levels: [Int]) -> [Int] {
        var order = Array(levels.indices)
        let odd = levels.filter { $0 % 2 != 0 }
        guard let lowest = odd.min(), let highest = levels.max() else { return order }
        for level in stride(from: highest, through: lowest, by: -1) {
            for (start, end) in runs(order, { levels[$0] >= level }) { order[start..<end].reverse() }
        }
        return order
    }

    static func strong(_ x: String) -> String? { (x == "R" || x == "EN" || x == "AN") ? "R" : x == "L" ? "L" : nil }

    /// N1: numbers count as right-to-left.
    static func asStrong(_ x: String) -> String { (x == "R" || x == "EN" || x == "AN") ? "R" : x }

    static func bracketPairs(_ chars: [CP], _ types: [String]) -> [(Int, Int)] {
        var stack: [(CP, Int)] = []  // (expected closing bracket, position)
        var pairs: [(Int, Int)] = []
        for (k, ch) in chars.enumerated() where types[k] == "ON" {
            if let closing = brackets[ch] {
                if stack.count < 63 { stack.append((closing, k)) }
            } else if closers.contains(ch) {
                for depth in stack.indices.reversed() where stack[depth].0 == ch {
                    pairs.append((stack[depth].1, k))
                    stack.removeSubrange(depth...)
                    break
                }
            }
        }
        return pairs
    }

    /// Candidate: reverse the whole line, then restore the order of its left-to-right runs.
    static func reverseRuns(_ visual: [CP]) -> [CP] {
        let reversed = visual.reversed().map(mirrored)
        let levels = bidiLevels(reversed, 1)
        var out: [CP] = []
        var i = 0
        while i < reversed.count {
            if levels[i] % 2 == 0 {
                var j = i
                while j < reversed.count && levels[j] % 2 == 0 { j += 1 }
                out += reversed[i..<j].reversed().map(mirrored)
                i = j
            } else {
                out.append(reversed[i])
                i += 1
            }
        }
        return out
    }

    /// Candidate: reverse the line but keep each left-to-right stretch (Latin words, numbers and the punctuation
    /// between them) together and in its own order.
    static func islands(_ visual: [CP], digitsJoin: Bool) -> [CP] {
        func kind(_ c: CP) -> String {
            let b = bidiClass(c)
            if b == "L" || (digitsJoin && (b == "EN" || b == "AN")) { return "ltr" }
            if b == "R" || b == "AL" { return "rtl" }
            return (b == "EN" || b == "AN") ? "digit" : "neutral"
        }
        let kinds = visual.map(kind)
        var tokens: [[CP]] = []
        var i = 0
        while i < visual.count {
            if kinds[i] == "ltr" || kinds[i] == "digit" {
                let k = kinds[i]
                var j = i
                var last = i
                while j < visual.count && kinds[j] != "rtl" && !((kinds[j] == "ltr" || kinds[j] == "digit") && kinds[j] != k) {
                    if kinds[j] == k { last = j }
                    j += 1
                }
                // a stretch that opens a bracket also takes its closing bracket
                while last + 1 < visual.count && closers.contains(visual[last + 1]) && openBrackets(Array(visual[i...last])) > 0 {
                    last += 1
                }
                tokens.append(Array(visual[i...last]))
                i = last + 1
            } else {
                tokens.append([mirrored(visual[i])])
                i += 1
            }
        }
        return tokens.reversed().flatMap { $0 }
    }

    static func openBrackets(_ s: [CP]) -> Int {
        [(CP(0x28), CP(0x29)), (0x5B, 0x5D), (0x7B, 0x7D)].reduce(0) { sum, p in
            sum + s.filter { $0 == p.0 }.count - s.filter { $0 == p.1 }.count
        }
    }
}
