// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/layout_detector.py, couplets.py, english.py and tables.py
// (Apache-2.0, https://github.com/iw4p/ketab-ocr). The resize in PilResize follows Pillow's resampling (MIT-CMU
// licence). Modified: ported from Python to Swift (by way of the C# port in apps/windows). See NOTICE in the
// repository root.
import Foundation

/// A page region found by the layout detector. Compared by identity, like the Python objects.
public final class Region: Hashable, @unchecked Sendable {
    public let label: String
    public let box: [Double]
    public let score: Double

    init(_ label: String, _ box: [Double], _ score: Double) { self.label = label; self.box = box; self.score = score }

    public static func == (a: Region, b: Region) -> Bool { a === b }
    public func hash(into h: inout Hasher) { h.combine(ObjectIdentifier(self)) }
}

func jsonStrings(_ s: String?) throws -> [String] {
    guard let data = s?.data(using: .utf8), let list = try JSONSerialization.jsonObject(with: data) as? [String] else {
        throw OnnxError(description: "a model is missing its metadata")
    }
    return list
}

/// Layout detector: an RT-DETRv2 model (a fine-tune of Docling's Heron, Apache-2.0). It finds page regions (text,
/// heading, footnote, picture, table, formula, ...). Post-processing is RT-DETR's: sigmoid scores, the top
/// (query, class) pairs, boxes from relative centre/size to page pixels.
public final class LayoutDetector: @unchecked Sendable {
    let session: OnnxSession
    let threshold: Double
    let labels: [String]
    let size: Int

    public init(model: Data, threads: Int = 0, threshold: Double = 0.3) throws {
        session = try OnnxSession(model: model, threads: threads)
        self.threshold = threshold
        labels = try jsonStrings(try session.metadata("labels"))
        size = try session.metadata("input_size").flatMap { Int($0) } ?? 640
    }

    func detect(_ page: Gray) throws -> [Region] {
        let small = PilResize.bilinear(page, size, size)
        let plane = small.count
        var x = [Float](repeating: 0, count: 3 * plane)
        for c in 0..<3 { for i in 0..<plane { x[c * plane + i] = Float(small[i]) / 255 } }
        let outputs = try session.run([("image", .float(x, [1, 3, Int64(size), Int64(size)]))])
        let logits = outputs[0].floats
        let boxes = outputs[1].floats
        let nQueries = outputs[0].shape[1]
        let nClasses = outputs[0].shape[2]
        let scores = logits.map { 1 / (1 + exp(-$0)) }
        let top = Array(scores.indices.sortedBy { -scores[$0] }.prefix(nQueries))  // stable
        let w = Double(page.width), h = Double(page.height)
        return top.filter { Double(scores[$0]) > threshold }.map { k in
            let q = k / nClasses
            let cx = Double(boxes[q * 4]), cy = Double(boxes[q * 4 + 1]), bw = Double(boxes[q * 4 + 2]), bh = Double(boxes[q * 4 + 3])
            return Region(labels[k % nClasses], [(cx - bw / 2) * w, (cy - bh / 2) * h, (cx + bw / 2) * w, (cy + bh / 2) * h],
                          Double(scores[k]))
        }
    }
}

/// Pillow's `Image.resize(..., BILINEAR)` for one 8-bit channel: a triangle filter widened when shrinking, in fixed
/// point, horizontal pass first.
enum PilResize {
    static let precisionBits = 32 - 8 - 2

    static func make(_ inSize: Int, _ outSize: Int) -> (bounds: [Int], k: [Int], kSize: Int) {
        let scale = Double(inSize) / Double(outSize)
        let filterScale = max(1, scale)
        let support = 1.0 * filterScale
        let kSize = Int(support.rounded(.up)) * 2 + 1
        var k = [Int](repeating: 0, count: outSize * kSize)
        var bounds = [Int](repeating: 0, count: outSize * 2)
        let ss = 1 / filterScale
        var weights = [Double](repeating: 0, count: kSize)
        for xx in 0..<outSize {
            let center = (Double(xx) + 0.5) * scale
            let xmin = max(Int(center - support + 0.5), 0)
            let xmax = min(Int(center + support + 0.5), inSize) - xmin
            var ww = 0.0
            for x in 0..<max(0, xmax) {
                let t = abs((Double(x + xmin) - center + 0.5) * ss)
                let w = t < 1 ? 1 - t : 0
                weights[x] = w
                ww += w
            }
            for x in 0..<max(0, xmax) {
                let w = ww != 0 ? weights[x] / ww : 0
                let one = Double(1 << precisionBits)
                k[xx * kSize + x] = w < 0 ? Int(-0.5 + w * one) : Int(0.5 + w * one)
            }
            bounds[xx * 2] = xmin
            bounds[xx * 2 + 1] = xmax
        }
        return (bounds, k, kSize)
    }

    static func clip8(_ v: Int) -> UInt8 { UInt8(min(max(v >> precisionBits, 0), 255)) }

    static func bilinear(_ src: Gray, _ outW: Int, _ outH: Int) -> [UInt8] {
        var w = src.width
        let h = src.height
        var data = src.pixels
        if outW != w {
            let c = make(w, outW)
            var out = [UInt8](repeating: 0, count: outW * h)
            for y in 0..<h {
                for xx in 0..<outW {
                    let xmin = c.bounds[xx * 2]
                    let xmax = c.bounds[xx * 2 + 1]
                    var ss = 1 << (precisionBits - 1)
                    for x in 0..<max(0, xmax) { ss += Int(data[y * w + x + xmin]) * c.k[xx * c.kSize + x] }
                    out[y * outW + xx] = clip8(ss)
                }
            }
            data = out
            w = outW
        }
        if outH != h {
            let c = make(h, outH)
            var out = [UInt8](repeating: 0, count: w * outH)
            for yy in 0..<outH {
                let ymin = c.bounds[yy * 2]
                let ymax = c.bounds[yy * 2 + 1]
                for x in 0..<w {
                    var ss = 1 << (precisionBits - 1)
                    for y in 0..<max(0, ymax) { ss += Int(data[(y + ymin) * w + x]) * c.k[yy * c.kSize + y] }
                    out[yy * w + x] = clip8(ss)
                }
            }
            data = out
        }
        return data
    }
}

/// A second reader for lines Ketab OCR read as (mostly) Latin: PaddleOCR's English PP-OCRv5 mobile recognizer.
public final class EnglishReader: @unchecked Sendable {
    static let persianLetterClass = "[ء-يپچژکگی]"
    static let latinLetter = Rx("[A-Za-z]")
    static let persianLetter = Rx(persianLetterClass)
    static let persianWord = Rx(persianLetterClass + "{3}")
    static let lineHeight = 48
    static let minWidth = 320
    static let maxWidth = 3200

    let session: OnnxSession
    let input: String
    let characters: [String]

    public init(model: Data, threads: Int = 0) throws {
        session = try OnnxSession(model: model, threads: threads)
        input = session.inputNames[0]
        characters = [""] + (try jsonStrings(try session.metadata("characters"))) + [" "]  // CTC blank first, space last
    }

    /// At least 3 Latin letters, Latin >= 70% of the letters, and no Persian word (3+ Persian letters in a row).
    static func looksEnglish(_ text: String) -> Bool {
        let latin = latinLetter.count(text)
        let persian = persianLetter.count(text)
        return latin >= 3 && Double(latin) >= 0.7 * Double(latin + persian) && !persianWord.isMatch(text)
    }

    /// One line crop -> (text, confidence: mean probability of the kept characters).
    func read(_ gray: Gray) throws -> (String, Double) {
        let lh = Self.lineHeight
        let ratio = Double(lh) * Double(gray.width) / Double(gray.height)
        let width = max(Self.minWidth, min(Self.maxWidth, Int(ratio)))
        let resizedW = min(width, Int(ratio.rounded(.up)))
        let resized = gray.resized(width: resizedW, height: lh, .linear)
        var x = [Float](repeating: 0, count: 3 * lh * width)
        for c in 0..<3 {
            for y in 0..<lh {
                for xx in 0..<resizedW { x[(c * lh + y) * width + xx] = (Float(resized.pixels[y * resizedW + xx]) / 255 - 0.5) / 0.5 }
            }
        }
        let out = try session.run([(input, .float(x, [1, 3, Int64(lh), Int64(width)]))])[0]
        let probs = out.floats
        let frames = out.shape[1]
        let classes = out.shape[2]
        var text = ""
        var sum = 0.0
        var kept = 0
        var prev = -1
        for t in 0..<frames {
            var best = 0
            for c in 1..<classes where probs[t * classes + c] > probs[t * classes + best] { best = c }
            if best != prev && best != 0 {
                text += best < characters.count ? characters[best] : ""
                sum += Double(probs[t * classes + best])
                kept += 1
            }
            prev = best
        }
        return (text.trimmed, kept > 0 ? sum / Double(kept) : 0)
    }
}

/// Couplet pairing: a small transformer over a page's lines that says which line is the other half of which. It sees
/// every line's geometry, a few text cues, the layout detector's region and the rules' own answer; two lines are a
/// couplet when each points to the other.
public final class CoupletModel: @unchecked Sendable {
    let session: OnnxSession

    static let roleNames = ["body", "heading", "header", "pagenum", "footnote", "poetry", "caption", "table", "figure_text", "other"]
    static let regionNames = ["text", "section_header", "page_header", "page_footer", "footnote", "caption", "picture", "table",
                              "formula", "list_item", "ornament"]
    static let regionAlias = ["title": "section_header", "code": "text", "key_value_region": "text", "form": "text",
                              "document_index": "text", "checkbox_selected": "ornament", "checkbox_unselected": "ornament"]
    static let figureTag = Rx("^(شکل|جدول|نمودار|تصویر|عکس|نقشه)")
    static let numbersOnly = Rx.full("[\\s\\-\u{2013}\u{2014}()\\[\\]۰-۹٠-٩0-9.:/]+")
    static let numbered = Rx("^[۰-۹0-9]+\\s*[.\\-)]")
    static let nBase = 33 + regionNames.count + 2
    static let nFeatures = nBase + roleNames.count + 3
    static let nPairwise = 10

    public init(model: Data, threads: Int = 0) throws { session = try OnnxSession(model: model, threads: threads) }

    /// -> [(right half, left half)]
    func pairs(_ boxes: [[Double]], _ texts: [String], _ width: Double, _ height: Double, _ regions: [Region],
               _ rules: Rules.Layout) throws -> [IntPair] {
        let n = boxes.count
        if n < 2 { return [] }
        let (f, g) = Self.features(boxes, texts, width, height, regions, rules)
        let scores = try session.run([
            ("lines", .float(f, [1, Int64(n), Int64(Self.nFeatures)])),
            ("pairwise", .float(g, [1, Int64(n), Int64(n), Int64(Self.nPairwise)])),
        ])[0].floats
        // [n, n + 1]; column n = no partner
        var partner = [Int](repeating: 0, count: n)
        for i in 0..<n {
            var best = 0
            for j in 1...n where scores[i * (n + 1) + j] > scores[i * (n + 1) + best] { best = j }
            partner[i] = best
        }
        return (0..<n).filter { partner[$0] < n && partner[partner[$0]] == $0 && $0 < partner[$0] }.map { i in
            let pair = [i, partner[i]].sortedBy { -boxes[$0][2] }
            return IntPair(pair[0], pair[1])
        }
    }

    static func features(_ boxes: [[Double]], _ texts: [String], _ width: Double, _ height: Double, _ regions: [Region],
                         _ rules: Rules.Layout) -> ([Float], [Float]) {
        let n = boxes.count
        let hm = max(4, Geo.lineHeight(boxes))
        let x0 = boxes.map { $0[0] }, y0 = boxes.map { $0[1] }, x1 = boxes.map { $0[2] }, y1 = boxes.map { $0[3] }
        let cx = (0..<n).map { (x0[$0] + x1[$0]) / 2 }
        let cy = (0..<n).map { (y0[$0] + y1[$0]) / 2 }
        let w = (0..<n).map { x1[$0] - x0[$0] }
        let h = (0..<n).map { y1[$0] - y0[$0] }
        let tx0 = Geo.percentile(x0, 10)
        let tx1 = Geo.percentile(x1, 90)
        let ty0 = y0.min()!
        let ty1 = y1.max()!
        let th = max(1, ty1 - ty0)
        let medianW = Geo.median(w)
        let nf = nFeatures
        var f = [Float](repeating: 0, count: n * nf)
        func set(_ i: Int, _ k: Int, _ v: Double) { f[i * nf + k] = Float(v) }
        func clip(_ v: Double, _ lo: Double, _ hi: Double) -> Double { min(max(v, lo), hi) }
        for i in 0..<n {
            set(i, 0, x0[i] / width); set(i, 1, x1[i] / width); set(i, 2, y0[i] / height); set(i, 3, y1[i] / height)
            set(i, 4, w[i] / width); set(i, 5, clip(h[i] / hm / 3, 0, 3)); set(i, 6, cx[i] / width); set(i, 7, cy[i] / height)
            set(i, 8, clip((tx1 - x1[i]) / hm / 10, -1, 3)); set(i, 9, clip((x0[i] - tx0) / hm / 10, -1, 3))
            set(i, 10, (y0[i] - ty0) / th); set(i, 11, (ty1 - y1[i]) / th)
            set(i, 12, clip(w[i] / max(1, medianW), 0, 3))
            var up: [Int] = []
            var down: [Int] = []
            for j in 0..<n where j != i {
                let overlap = min(x1[j], x1[i]) - max(x0[j], x0[i]) > 0.3 * min(w[j], w[i])
                if overlap && y1[j] <= cy[i] { up.append(j) }
                if overlap && y0[j] >= cy[i] { down.append(j) }
            }
            set(i, 13, up.isEmpty ? 3 : clip((y0[i] - up.map { y1[$0] }.max()!) / hm / 5, 0, 3))
            set(i, 14, down.isEmpty ? 3 : clip((down.map { y0[$0] }.min()! - y1[i]) / hm / 5, 0, 3))
            let row = (0..<n).filter { abs(cy[$0] - cy[i]) < 0.5 * hm }
            set(i, 15, Double(row.count) / 4)
            set(i, 16, Double(row.filter { x1[$0] > x1[i] }.count) / 4)
            set(i, 17, clip(Geo.median(row.map { h[$0] }) / max(1, h[i]), 0, 3))
            if !up.isEmpty {
                var j = up[0]  // first of the highest, like argmax
                for k in up where y1[k] > y1[j] { j = k }
                set(i, 18, clip((x1[j] - x1[i]) / hm / 5, -3, 3))
                set(i, 19, clip((x0[i] - x0[j]) / hm / 5, -3, 3))
                set(i, 20, clip(h[j] / max(1, h[i]), 0, 3))
            }
            if !down.isEmpty {
                var j = down[0]
                for k in down where y0[k] < y0[j] { j = k }
                set(i, 21, clip((x1[j] - x1[i]) / hm / 5, -3, 3))
                set(i, 22, clip(h[j] / max(1, h[i]), 0, 3))
            }
            let t = texts[i].trimmed
            let cps = Array(t.unicodeScalars)
            let length = cps.count
            set(i, 23, length > 0 ? 1 : 0)
            set(i, 24, Double(min(length, 200)) / 100)
            set(i, 25, length > 0 && numbersOnly.isMatch(t) ? 1 : 0)
            set(i, 26, length > 0 && ["-", "\u{2013}", "\u{2014}", "\u{2022}", "\u{25AA}", "*"].contains(cps[0]) ? 1 : 0)
            set(i, 27, numbered.isMatch(t) ? 1 : 0)
            set(i, 28, figureTag.isMatch(t) ? 1 : 0)
            set(i, 29, t.hasSuffix(":") ? 1 : 0)
            set(i, 30, Double(cps.filter { $0.value < 128 && $0.properties.isAlphabetic }.count) / Double(max(1, length)))
            set(i, 31, width / height)
            set(i, 32, Double(n) / 100)
        }
        for i in 0..<n {
            var region: Region? = nil
            for r in regions where Geo.containsCenter(r.box, boxes[i]) {
                if region == nil || Geo.area(r.box) < Geo.area(region!.box) { region = r }  // first of the smallest
            }
            guard let region else {
                set(i, 33 + regionNames.count, 1)
                continue
            }
            let label = regionAlias[region.label] ?? region.label
            if let k = regionNames.firstIndex(of: label) { set(i, 33 + k, 1) }
            set(i, 34 + regionNames.count, region.score)
        }
        // the rules' answer as input: the model learned where to trust it
        var position: [Int: Int] = [:]
        for (k, i) in rules.order.enumerated() { position[i] = k }
        var partner: [Int: Int] = [:]
        for p in rules.pairs { partner[p.a] = p.b }
        for p in rules.pairs { partner[p.b] = p.a }
        for i in 0..<n {
            let role = rules.roles[i]?.rawValue ?? "body"
            set(i, nBase + max(0, roleNames.firstIndex(of: role) ?? -1), 1)
            set(i, nBase + roleNames.count, rules.starts.contains(i) ? 1 : 0)
            set(i, nBase + roleNames.count + 1, partner[i] != nil ? 1 : 0)
            set(i, nBase + roleNames.count + 2, Double(position[i] ?? n) / Double(max(1, n)))
        }
        let np = nPairwise
        var g = [Float](repeating: 0, count: n * n * np)
        func gi(_ i: Int, _ j: Int, _ k: Int) -> Int { (i * n + j) * np + k }
        var k = 0
        while k + 1 < rules.order.count { g[gi(rules.order[k], rules.order[k + 1], 8)] = 1; k += 1 }
        for (p, q) in partner { g[gi(p, q, 9)] = 1 }
        for i in 0..<n {
            for j in 0..<n {
                g[gi(i, j, 0)] = Float((cx[j] - cx[i]) / width)
                g[gi(i, j, 1)] = Float((cy[j] - cy[i]) / height)
                g[gi(i, j, 2)] = Float(clip((y0[j] - y1[i]) / hm / 5, -3, 3))
                g[gi(i, j, 3)] = Float(clip((x1[j] - x0[i]) / hm / 10, -3, 3))
                let minW = max(1, min(w[i], w[j]))
                let minH = max(1, min(h[i], h[j]))
                g[gi(i, j, 4)] = Float(clip((min(x1[i], x1[j]) - max(x0[i], x0[j])) / minW, -2, 1))
                g[gi(i, j, 5)] = Float(clip((min(y1[i], y1[j]) - max(y0[i], y0[j])) / minH, -2, 1))
                g[gi(i, j, 6)] = Float(clip((x1[j] - x1[i]) / hm / 10, -3, 3))
                g[gi(i, j, 7)] = Float(clip((x0[j] - x0[i]) / hm / 10, -3, 3))
            }
        }
        return (f, g)
    }
}

/// Table -> rows of cells (right to left). The table model (SLANet+, PaddleOCR's table structure model in RapidAI's
/// ONNX export, Apache-2.0) gives the grid from the table's image; our reader's lines are put into the cell they
/// overlap most. Without a grid the rows and columns come from where the text sits (`cellsFromText`).
public final class TableModel: @unchecked Sendable {
    static let size = 488
    static let mean: [Float] = [0.485, 0.456, 0.406]
    static let std: [Float] = [0.229, 0.224, 0.225]
    static let td: Set<String> = ["<td>", "<td", "<td></td>"]
    static let pad = 8

    let session: OnnxSession
    let input: String
    let tokens: [String]

    public init(model: Data, threads: Int = 0) throws {
        session = try OnnxSession(model: model, threads: threads)
        input = session.inputNames[0]
        guard let character = try session.metadata("character") else { throw OnnxError(description: "the table model has no tokens") }
        var chars = character.replacingOccurrences(of: "\r\n", with: "\n").replacingOccurrences(of: "\r", with: "\n")
            .components(separatedBy: "\n")  // Kotlin's lines()
        if !chars.contains("<td></td>") { chars.append("<td></td>") }
        if let k = chars.firstIndex(of: "<td>") { chars.remove(at: k) }
        tokens = ["sos"] + chars + ["eos"]
    }

    struct Cell { let box: [Double]; let row: Int; let col: Int; var rowspan = 1; var colspan = 1 }

    /// Rows of cell text, right to left; `spans`: each cell's (rowspan, colspan) when there are merged cells.
    struct Table { let rows: [[String]]; let spans: [[[Int]]] }

    static func spanValue(_ attr: String) -> Int {
        let digits = String(attr.unicodeScalars.filter { CharacterSet.decimalDigits.contains($0) }.map(Character.init))
        return digits.isEmpty ? 1 : max(1, Int(Geo.toAscii(digits)) ?? 1)
    }

    static func decode(_ tokens: [String], _ probs: [Float], _ nTokens: Int, _ steps: Int, _ boxes: [Float], _ boxSize: Int,
                       _ side: Double, _ x0: Double, _ y0: Double) -> [Cell] {
        var seq: [(token: String, k: Int)] = []
        for k in 0..<steps {
            var best = 0
            for c in 1..<nTokens where probs[k * nTokens + c] > probs[k * nTokens + best] { best = c }
            let token = tokens[best]
            if token == "eos" && k > 0 { break }
            if token != "sos" && token != "eos" { seq.append((token, k)) }
        }
        var cells: [Cell] = []
        var taken = Set<[Int]>()
        var row = 0, col = 0, i = 0
        while i < seq.count {
            let (token, k) = seq[i]
            if token == "<tr>" {
                col = 0
            } else if token == "</tr>" {
                row += 1
            } else if td.contains(token) {
                var rowspan = 1
                var colspan = 1
                if token == "<td" {  // attributes until '>'
                    while i + 1 < seq.count && !seq[i + 1].token.hasPrefix(">") {
                        i += 1
                        let attr = seq[i].token
                        if attr.contains("colspan=") { colspan = spanValue(attr) } else if attr.contains("rowspan=") { rowspan = spanValue(attr) }
                    }
                }
                while taken.contains([row, col]) { col += 1 }
                let q = (0..<boxSize).map { Double(boxes[k * boxSize + $0]) * side }  // fractions of the square
                if q.contains(where: { $0 != 0 }) {
                    let xs = q.enumerated().filter { $0.offset % 2 == 0 }.map(\.element)
                    let ys = q.enumerated().filter { $0.offset % 2 == 1 }.map(\.element)
                    cells.append(Cell(box: [xs.min()! + x0, ys.min()! + y0, xs.max()! + x0, ys.max()! + y0], row: row, col: col,
                                      rowspan: rowspan, colspan: colspan))
                }
                for r in row..<(row + rowspan) { for c in col..<(col + colspan) { taken.insert([r, c]) } }
                col += colspan
            }
            i += 1
        }
        return cells
    }

    /// The model's cells filled with our lines (each to the cell it overlaps most); nil without a real grid.
    static func gridTable(_ cells: [Cell], _ boxes: [[Double]], _ texts: [String]) -> Table? {
        if cells.count < 2 { return nil }
        var got: [Int: [Int]] = [:]
        for i in boxes.indices {
            var best = 0
            for k in 1..<cells.count where better(fit(boxes[i], cells[k].box), fit(boxes[i], cells[best].box)) { best = k }
            got[best, default: []].append(i)
        }
        var rows: [[String]] = []
        var spans: [[[Int]]] = []
        for r in Set(cells.map(\.row)).sorted() {
            let ks = cells.indices.filter { cells[$0].row == r }.sortedBy { -cells[$0].col }  // RTL
            rows.append(ks.map { join(got[$0] ?? [], boxes, texts) })
            spans.append(ks.map { [cells[$0].rowspan, cells[$0].colspan] })
        }
        let plain = spans.allSatisfy { $0.allSatisfy { $0[0] == 1 && $0[1] == 1 } }
        return Table(rows: rows, spans: plain ? [] : spans)
    }

    static func fit(_ line: [Double], _ cell: [Double]) -> (Double, Double) {
        let overlap = max(0, min(line[2], cell[2]) - max(line[0], cell[0])) * max(0, min(line[3], cell[3]) - max(line[1], cell[1]))
        let distance = abs(line[0] + line[2] - cell[0] - cell[2]) + abs(line[1] + line[3] - cell[1] - cell[3])
        return (overlap, -distance)
    }

    static func better(_ a: (Double, Double), _ b: (Double, Double)) -> Bool { a.0 > b.0 || (a.0 == b.0 && a.1 > b.1) }

    /// A cell's lines in reading order: top to bottom, right to left within a line's height.
    static func join(_ ids: [Int], _ boxes: [[Double]], _ texts: [String]) -> String {
        if ids.isEmpty { return "" }
        var h = Geo.median(ids.map { boxes[$0][3] - boxes[$0][1] })
        if h == 0 { h = 1 }
        let order = stableSorted(ids) { [Double(pyRound(boxes[$0][1] / (0.7 * h))), -boxes[$0][2]] }
        return order.map { texts[$0] }.filter { !$0.isEmpty }.joined(separator: " ").trimmed
    }

    /// Lines inside a table -> rows (by height) x columns (by empty vertical bands), right to left.
    static func cellsFromText(_ boxes: [[Double]], _ texts: [String]) -> [[String]] {
        if boxes.isEmpty { return [] }
        let hm = Geo.median(boxes.map { $0[3] - $0[1] })
        let edges = columnEdges(boxes, hm)
        let nCols = edges.count - 1
        var rows: [(cy: Double, ids: [Int])] = []
        for i in boxes.indices.sortedBy({ (boxes[$0][1] + boxes[$0][3]) / 2 }) {
            let cy = (boxes[i][1] + boxes[i][3]) / 2
            let col = column(boxes[i], edges)
            if let last = rows.last, cy - last.cy < 0.7 * hm, last.ids.allSatisfy({ column(boxes[$0], edges) != col }) {
                rows[rows.count - 1].ids.append(i)
            } else {
                rows.append((cy, [i]))
            }
        }
        return rows.map { row in
            var cells = [String](repeating: "", count: nCols)
            for i in row.ids.sortedBy({ boxes[$0][1] }) {
                let c = column(boxes[i], edges)
                cells[c] = "\(cells[c]) \(texts[i])".trimmed
            }
            return cells.reversed()
        }
    }

    static func columnEdges(_ boxes: [[Double]], _ hm: Double) -> [Double] {
        let x0 = boxes.map { $0[0] }.min()!
        let x1 = boxes.map { $0[2] }.max()!
        var cover = [Int](repeating: 0, count: Int(x1 - x0) + 2)
        for b in boxes {
            var x = Int(b[0] - x0)
            while x <= min(Int(b[2] - x0), cover.count - 1) { cover[x] += 1; x += 1 }
        }
        var cuts: [Double] = []
        var run = 0
        for x in cover.indices {
            if cover[x] == 0 {
                run += 1
                continue
            }
            if Double(run) > 0.6 * hm { cuts.append(x0 + Double(x) - Double(run) / 2) }
            run = 0
        }
        return [x0 - 1] + cuts + [x1 + 1]
    }

    static func column(_ box: [Double], _ edges: [Double]) -> Int {
        let cx = (box[0] + box[2]) / 2
        let k = (0..<(edges.count - 1)).first { edges[$0] <= cx && cx <= edges[$0 + 1] } ?? 0
        return min(max(k, 0), edges.count - 2)
    }

    /// The grid of the table at `box` on the page.
    func cells(_ gray: Gray, _ box: [Int]) throws -> [Cell] {
        let x0 = max(0, box[0] - Self.pad)
        let y0 = max(0, box[1] - Self.pad)
        let x1 = min(gray.width, box[2] + Self.pad)
        let y1 = min(gray.height, box[3] + Self.pad)
        if x1 <= x0 || y1 <= y0 { return [] }
        let crop = gray.crop(x0: x0, y0: y0, x1: x1, y1: y1)
        let h = y1 - y0
        let w = x1 - x0
        let ratio = Double(Self.size) / Double(max(h, w))
        let sw = max(1, Int(Double(w) * ratio))
        let sh = max(1, Int(Double(h) * ratio))
        let small = crop.resized(width: sw, height: sh, .linear)
        let size = Self.size
        var x = [Float](repeating: 0, count: 3 * size * size)
        for c in 0..<3 {
            for yy in 0..<sh {
                for xx in 0..<sw { x[(c * size + yy) * size + xx] = (Float(small.pixels[yy * sw + xx]) / 255 - Self.mean[c]) / Self.std[c] }
            }
        }
        let outputs = try session.run([(input, .float(x, [1, 3, Int64(size), Int64(size)]))])
        guard let p = outputs.firstIndex(where: { $0.shape.last == tokens.count }) else { return [] }
        let probs = outputs[p]
        let boxes = outputs[p == 0 ? 1 : 0]
        return Self.decode(tokens, probs.floats, tokens.count, probs.shape[1], boxes.floats, boxes.shape.last!, Double(max(h, w)),
                           Double(x0), Double(y0))
    }
}
