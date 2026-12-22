// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/layout/analyze.py, layout/assets.py, lines/detect.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the C# port in apps/windows). See NOTICE in the repository root.
import Foundation

/// The models book mode runs on every page.
public final class BookModels: @unchecked Sendable {
    public let reader: KetabOcr  // with the line finder
    public let layout: LayoutDetector
    public let couplets: CoupletModel
    public let english: EnglishReader?
    public let tables: TableModel?

    public init(reader: KetabOcr, layout: LayoutDetector, couplets: CoupletModel, english: EnglishReader? = nil, tables: TableModel? = nil) {
        self.reader = reader; self.layout = layout; self.couplets = couplets; self.english = english; self.tables = tables
    }

    /// The models from a folder laid out as the model pack: models/v10.onnx and book/*.onnx.
    public convenience init(folder: URL, threads: Int = 0) throws {
        func data(_ path: String) throws -> Data { try Data(contentsOf: folder.appendingPathComponent(path)) }
        func optional(_ path: String) -> Data? { try? data(path) }
        try self.init(
            reader: KetabOcr(reader: data("models/v10.onnx"), lines: data("book/lines.onnx"), threads: threads),
            layout: LayoutDetector(model: data("book/layout.onnx"), threads: threads),
            couplets: CoupletModel(model: data("book/couplets.onnx"), threads: threads),
            english: optional("book/english.onnx").map { try EnglishReader(model: $0, threads: threads) },
            tables: optional("book/tables.onnx").map { try TableModel(model: $0, threads: threads) })
    }
}

/// One analysed page and the boxes (page pixels, with margin) of its asset crops by file name.
public struct AnalyzedPage {
    public let page: Page
    public let crops: [String: [Int]]
}

/// Page image in, structured page out:
/// 1. lines: the line finder boxes every text line;
/// 2. regions: the layout detector finds pictures, tables, formulas, ornaments and text regions;
/// 3. text: Ketab OCR reads every line; lines it reads as English go to the English reader too;
/// 4. layout: rules + the detector's regions give roles, reading order and paragraph starts; the footnote separator
///    rule and the watermark test adjust roles; the couplet model pairs the halves of verse lines;
/// 5. assets: picture/table crops, table cells, captions linked to their picture.
public enum Analyze {
    static let assetLabels: Set<String> = ["picture", "table", "formula", "ornament"]
    static let assetMinScore = 0.5
    static let figureLabels: Set<String> = ["picture"]
    static let codeChars = "[\\x{20}-\\x{7e}\u{201C}\u{201D}\u{2019}\u{2018}]"
    static let codeLine = Rx.full("^\(codeChars)*[=()\\[\\]{}:;#\"']\(codeChars)*$")
    static let statement = Rx.full(
        "^\(codeChars)*(\(Geo.w)\\s*[-+*/%]?=\\s*\\S|^\\s*(import|from|def|class|return|#include|public|private)\\b|;\\s*$)\(codeChars)*$")
    static let neverVerse: Set<Role> = [.code, .table, .figureText, .pageNumber]
    static let regionRole: [String: Role] = [
        "text": .body, "list_item": .body, "formula": .body, "code": .code, "section_header": .heading, "title": .heading,
        "page_header": .header, "page_footer": .pageNumber, "footnote": .footnote, "caption": .caption, "table": .table,
        "picture": .figureText,
    ]
    static let watermarkLo = 205.0  // faint grey print: no real line falls in this band
    static let watermarkHi = 235.0
    static let textPictureLines = 8
    static let textPictureShare = 0.6
    static let snippetLines = 8.0
    static let fewLinesMax = 2  // FEW_LINES
    static let textCover = 0.5
    static let textInk = 0.85
    static let wholePage = 0.85
    static let word = Rx("[ء-يٱ-ۓۺ-ۼ]{2,}")
    static let letters = Rx("[\\p{L}\\p{Nl}\\p{No}]{2,}")
    static let digits = "[0-9۰-۹٠-٩]+"
    static let pageOf = Rx.full(
        "^[\\s\\-\u{2013}\u{2014}]*(?:(?:صفحه|page)\\s*\(digits)(?:\\s*(?:از|of|/)\\s*\(digits))?|\(digits)\\s*(?:از|of)\\s*\(digits))[\\s\\-\u{2013}\u{2014}]*$",
        ignoreCase: true)
    static let bareNumber = Rx.full("^[\\s\\-\u{2013}\u{2014}]*\(digits)[\\s\\-\u{2013}\u{2014}]*$")

    /// What the models see on a page, before any layout decision.
    struct Detections {
        let boxes: [[Double]]
        let texts: [String]  // logical order
        let visuals: [String]  // visual order, as the reader saw the line
        let confidences: [Double]  // how sure the reader was of each line
        let english: Set<Int>  // lines read by the English reader
        let regions: [Region]
    }

    public static func analyzePage(_ models: BookModels, name: String, gray: Gray, source: Source? = nil) throws -> AnalyzedPage {
        try buildPage(name, gray, detect(models, gray), models.couplets, source, models.tables)
    }

    static func detect(_ models: BookModels, _ gray: Gray) throws -> Detections {
        var boxes = Boxes.partOverlaps(try models.reader.detectLines(gray).map { [$0.x0, $0.y0, $0.x1, $0.y1] }, gray)
        let regions = try models.layout.detect(gray)
        var read = try readLines(models, gray, boxes)
        let joined = Boxes.verseRows(boxes, read.texts)
        if joined != boxes {  // a page of couplets with half-lines in pieces: read the joined lines
            boxes = joined
            read = try readLines(models, gray, boxes)
        }
        return Detections(boxes: boxes, texts: read.texts, visuals: read.visuals, confidences: read.confidences,
                          english: read.english, regions: regions)
    }

    static func readLines(_ models: BookModels, _ gray: Gray, _ boxes: [[Double]]) throws
        -> (texts: [String], visuals: [String], confidences: [Double], english: Set<Int>) {
        let crops = boxes.map { lineCrop(gray, $0) }
        let reads = crops.isEmpty ? [] : try models.reader.recognize(crops, crop: true, split: false)
        var texts = reads.map(\.text)
        var visuals = reads.map(\.visual)
        var confidences = reads.map { Double($0.confidence) }
        var english = Set<Int>()
        if let reader = models.english {
            for i in reads.indices where EnglishReader.looksEnglish(reads[i].visual) {
                let (text, confidence) = try reader.read(crops[i])
                if !text.isEmpty && confidence > Double(reads[i].confidence) {
                    texts[i] = text
                    visuals[i] = text
                    confidences[i] = confidence
                    english.insert(i)
                }
            }
        }
        return (texts, visuals, confidences, english)
    }

    /// The line with a margin: 0.3 line heights left and right, 0.1 above and below; past the image's edge the margin
    /// is paper, as the reader saw in training.
    public static func lineCrop(_ gray: Gray, _ b: [Double]) -> Gray {
        let h = max(4, b[3] - b[1])
        let want = [pyRound(b[0] - 0.3 * h), pyRound(b[1] - 0.1 * h), pyRound(b[2] + 0.3 * h), pyRound(b[3] + 0.1 * h)]
        let x0 = max(0, want[0])
        let y0 = max(0, want[1])
        let x1 = min(gray.width, want[2])
        let y1 = min(gray.height, want[3])
        let crop = gray.crop(x0: x0, y0: y0, x1: max(x0, x1), y1: max(y0, y1))
        let pad = [y0 - want[1], want[3] - y1, x0 - want[0], want[2] - x1]  // top, bottom, left, right
        if crop.pixels.isEmpty || !pad.contains(where: { $0 > 0 }) { return crop }
        let paper = UInt8(Int(percentile(histogram(crop.pixels), crop.pixels.count, 90)))
        let (t, bt, l, r) = (max(0, pad[0]), max(0, pad[1]), max(0, pad[2]), max(0, pad[3]))
        var out = Gray(width: crop.width + l + r, height: crop.height + t + bt, value: paper)
        for y in 0..<crop.height {
            for x in 0..<crop.width { out[y + t, x + l] = crop[y, x] }
        }
        return out
    }

    static func buildPage(_ name: String, _ gray: Gray, _ det: Detections, _ couplets: CoupletModel, _ source: Source?,
                          _ tables: TableModel?) throws -> AnalyzedPage {
        let width = gray.width
        let height = gray.height
        let texty = textPictures(det.regions, det.boxes, det.texts, Double(width * height))
        var tabular = tablesSeenAsPictures(det.regions, det.boxes, det.texts)
        tabular.formUnion(coveredByText(det.regions, det.boxes, det.texts, gray))
        var regions = det.regions.filter {
            !(texty.contains($0) && Geo.area($0.box) >= wholePage * Double(width * height)) && !tabular.contains($0)
        }
        let layout: StructureResult
        let roles: [Role]
        if fewLines(det.boxes, height) {
            regions = []
            layout = plain(det.boxes)
            roles = layout.roles
        } else {
            layout = try structure(det.boxes, det.texts, regions, gray, couplets)
            roles = layout.roles.enumerated().map { pageOf.isMatch(det.texts[$0.offset]) ? Role.pageNumber : $0.element }
        }
        let lines = det.boxes.indices.map { i in
            Line(box: det.boxes[i].map(pyRound), text: det.texts[i], visual: det.visuals[i], role: roles[i],
                 start: layout.starts.contains(i), reader: det.english.contains(i) ? "english" : "ketab",
                 confidence: det.confidences[i])
        }
        let (assets, crops) = try makeAssets(name, gray, width, height, regions, det.boxes, det.texts, texty, tables)
        linkCaptions(assets, lines, height)
        let page = Page(name: name, width: width, height: height, lines: lines, order: layout.order, pairs: layout.pairs,
                        assets: assets, source: source, entries: layout.entries)
        return AnalyzedPage(page: page, crops: crops)
    }

    struct StructureResult {
        let roles: [Role]
        let order: [Int]
        let starts: Set<Int>
        let pairs: [IntPair]
        let entries: [IntPair]
    }

    /// Roles, reading order, paragraph starts and couplets from the lines, their text and the detector's regions.
    static func structure(_ boxes: [[Double]], _ texts: [String], _ regions: [Region], _ gray: Gray,
                          _ couplets: CoupletModel) throws -> StructureResult {
        let width = Double(gray.width), height = Double(gray.height)
        var hints: [Int: Role] = [:]
        for i in boxes.indices { hints[i] = hint(boxes[i], regions) }
        let figures = regions.filter { figureLabels.contains($0.label) && $0.score >= assetMinScore }.map(\.box)
        let base = Rules.run(boxes, texts, width, height, hints, figures)
        var roles = boxes.indices.map { base.roles[$0] ?? .body }
        if !boxes.isEmpty {
            let assets = regions.filter { ($0.label == "table" || $0.label == "picture") && $0.score >= assetMinScore }.map(\.box)
            let rules = Footnotes.separatorRules(gray)
            let spread = Rules.splitSpread(boxes, width, height)
            let parts = spread.map { [$0.right, $0.left] } ?? [Array(boxes.indices)]
            for ids in parts {  // each page on its own
                var local: [Int: Role] = [:]
                for (k, i) in ids.enumerated() { local[k] = roles[i] }
                let found = Footnotes.applySeparatorRule(local, ids.map { boxes[$0] }, gray, rules, assets)
                for (k, i) in ids.enumerated() { roles[i] = found[k]! }
            }
            dropWatermarks(&roles, boxes, gray)
            extendCode(&roles, boxes, texts)
        }
        let pairs = coupletPairs(try couplets.pairs(boxes, texts, width, height, regions, base), roles, base, texts)
        for p in pairs {
            roles[p.a] = .poetry
            roles[p.b] = .poetry
        }
        let order = pairsInOrder(base.order, pairs.filter { rtl(texts[$0.a]) && rtl(texts[$0.b]) })
        return StructureResult(roles: roles, order: order, starts: base.starts, pairs: pairs, entries: base.entries)
    }

    /// An image of at most fewLinesMax lines stacked one above the other (a screenshot crop, a button, a lone number),
    /// no taller than snippetLines line heights. Book rules (page numbers, list marks, blocks, pictures) misread such
    /// crops. Two lines side by side (a couplet) are not.
    static func fewLines(_ boxes: [[Double]], _ height: Int) -> Bool {
        if boxes.isEmpty || boxes.count > fewLinesMax || Double(height) > snippetLines * Geo.lineHeight(boxes) { return false }
        if boxes.count == 2 {
            let sorted = boxes.enumerated().sorted { ($0.element[1], $0.offset) < ($1.element[1], $1.offset) }.map(\.element)
            let (a, b) = (sorted[0], sorted[1])
            if b[1] < a[3] - 0.3 * (a[3] - a[1]) { return false }
        }
        return true
    }

    /// Lines top to bottom, all body text, one paragraph.
    static func plain(_ boxes: [[Double]]) -> StructureResult {
        let order = boxes.indices.sorted { (boxes[$0][1], $0) < (boxes[$1][1], $1) }
        return StructureResult(roles: boxes.map { _ in .body }, order: order, starts: [order[0]], pairs: [], entries: [])
    }

    /// More Persian or Arabic letters than Latin ones: a line read right to left.
    static func rtl(_ text: String) -> Bool {
        let scalars = text.unicodeScalars
        return scalars.filter { (0x0600...0x06FF).contains($0.value) }.count
            > scalars.filter { ("A"..."Z").contains($0) || ("a"..."z").contains($0) }.count
    }

    /// The reading order with each couplet as right half then left half, where the first of the two stood. The rules
    /// may have missed a couplet the model found, ordering its halves as two separate lines. Only right-to-left pairs
    /// are passed in: Latin side-by-side lines (answer options) keep the rules' order.
    static func pairsInOrder(_ order: [Int], _ pairs: [IntPair]) -> [Int] {
        var out = order
        for p in pairs {
            let (right, left) = (p.a, p.b)
            guard let r = out.firstIndex(of: right), let l = out.firstIndex(of: left) else { continue }
            let at = min(r, l)
            out.removeAll { $0 == right || $0 == left }
            out.insert(contentsOf: [right, left], at: at)
        }
        return out
    }

    /// Code the detector missed: stacked statements are a code block, and program-like lines next to code are code.
    static func extendCode(_ roles: inout [Role], _ boxes: [[Double]], _ texts: [String]) {
        let h = Geo.lineHeight(boxes)
        func stacked(_ i: Int, _ j: Int) -> Bool {
            let b = boxes[i], c = boxes[j]
            return min(b[2], c[2]) - max(b[0], c[0]) > 0 && max(b[1] - c[3], c[1] - b[3]) < 0.8 * h
        }
        let statements = roles.indices.filter { [.body, .footnote, .caption].contains(roles[$0]) && statement.isMatch(texts[$0]) }
        let toCode = statements.filter { i in statements.contains { $0 != i && stacked(i, $0) } }
        for i in toCode { roles[i] = .code }
        var grew = true
        while grew {
            grew = false
            let code = roles.indices.filter { roles[$0] == .code }
            for i in roles.indices {
                if [.code, .heading, .pageNumber, .header].contains(roles[i]) || !codeLine.isMatch(texts[i]) { continue }
                if code.contains(where: { stacked(i, $0) }) {
                    roles[i] = .code
                    grew = true
                }
            }
        }
    }

    /// The model's couplets, minus lines that can't be verse, and none when the paired rows don't rhyme.
    static func coupletPairs(_ found: [IntPair], _ roles: [Role], _ base: Rules.Layout, _ texts: [String]) -> [IntPair] {
        let inEntry = Set(base.entries.flatMap { [$0.a, $0.b] })
        let pairs = found.filter { p in ![p.a, p.b].contains { neverVerse.contains(roles[$0]) || inEntry.contains($0) } }
        return Rules.isVerse(pairs, texts) == false ? [] : pairs
    }

    static func hint(_ box: [Double], _ regions: [Region]) -> Role {
        var best: Region? = nil
        for r in regions where Geo.containsCenter(r.box, box) {
            if best == nil || Geo.area(r.box) < Geo.area(best!.box) { best = r }
        }
        guard let best else { return .body }
        return regionRole[best.label] ?? .other
    }

    /// Faint repeated watermark text (light grey) on a page that also has dark text is not part of the book.
    static func dropWatermarks(_ roles: inout [Role], _ boxes: [[Double]], _ gray: Gray) {
        let ink = boxes.map { b -> Double in
            let x0 = max(0, Int(b[0]))
            let y0 = max(0, Int(b[1]))
            let x1 = min(gray.width, Int(b[2]))
            let y1 = min(gray.height, Int(b[3]))
            if !(b[3] > b[1] && b[2] > b[0] && x1 > x0 && y1 > y0) { return 255 }
            var hist = [Int](repeating: 0, count: 256)
            for y in y0..<y1 { for x in x0..<x1 { hist[Int(gray[y, x])] += 1 } }
            return percentile(hist, (x1 - x0) * (y1 - y0), 3)
        }
        if ink.min()! >= 150 { return }
        for i in roles.indices where watermarkLo < ink[i] && ink[i] < watermarkHi { roles[i] = .other }
    }

    static func wordyLines(_ r: Region, _ boxes: [[Double]], _ texts: [String]) -> (wordy: Int, inside: Int) {
        let inside = boxes.indices.filter { Geo.containsCenter(r.box, boxes[$0]) }
        return (inside.filter { word.count(texts[$0]) >= 2 }.count, inside.count)
    }

    /// The picture regions that are made of text lines (an org chart, scanned text). A picture covering the whole
    /// image (wholePage of pageArea: a screenshot crop the detector took for a picture) needs only one line with a
    /// Persian/Arabic word, as long as such lines are most of its lines.
    static func textPictures(_ regions: [Region], _ boxes: [[Double]], _ texts: [String], _ pageArea: Double = 0) -> Set<Region> {
        Set(regions.filter { r in
            if r.label != "picture" || r.score < assetMinScore { return false }
            let (wordy, inside) = wordyLines(r, boxes, texts)
            if wordy >= textPictureLines && Double(wordy) >= textPictureShare * Double(inside) { return true }
            if pageArea == 0 || Geo.area(r.box) < wholePage * pageArea { return false }
            let worded = boxes.indices.filter { Geo.containsCenter(r.box, boxes[$0]) && word.isMatch(texts[$0]) }.count
            return worded > 0 && Double(worded) >= textPictureShare * Double(inside)
        })
    }

    /// Picture regions also found as a table that hold enough lines of words: the table is kept.
    static func tablesSeenAsPictures(_ regions: [Region], _ boxes: [[Double]], _ texts: [String]) -> Set<Region> {
        let tables = regions.filter { $0.label == "table" && $0.score >= assetMinScore }
        return Set(regions.filter { r in
            r.label == "picture" && tables.contains { Geo.iou(r.box, $0.box) > 0.6 } && wordyLines(r, boxes, texts).wordy >= textPictureLines
        })
    }

    /// In an image of a few lines (a cut-out paragraph): the picture and ornament regions that are really text, and
    /// pictures too unsure to be kept as an image (their lines must not vanish either).
    static func coveredByText(_ regions: [Region], _ boxes: [[Double]], _ texts: [String], _ gray: Gray) -> Set<Region> {
        let height = gray.height
        let width = gray.width
        let pictures = regions.filter { $0.label == "picture" || $0.label == "ornament" }
        if boxes.isEmpty || pictures.isEmpty || Double(height) > snippetLines * Geo.lineHeight(boxes) { return [] }
        let threshold = gray.otsu()
        let ink = gray.pixels.map { Double($0) <= threshold }
        var inLines = [Bool](repeating: false, count: width * height)
        for b in boxes {
            var y = Int(max(0, b[1]))
            while y < min(height, Int(b[3].rounded(.up))) {
                var x = Int(max(0, b[0]))
                while x < min(width, Int(b[2].rounded(.up))) { inLines[y * width + x] = true; x += 1 }
                y += 1
            }
        }
        func bounds(_ r: Region) -> [Int] {
            [Int(max(0, r.box[0])), Int(max(0, r.box[1])), min(width, Int(r.box[2].rounded(.up))), min(height, Int(r.box[3].rounded(.up)))]
        }
        func share(_ r: Region) -> Double {
            let bb = bounds(r)
            var total = 0, inside = 0
            if bb[3] > bb[1] && bb[2] > bb[0] {
                for y in bb[1]..<bb[3] {
                    for x in bb[0]..<bb[2] where ink[y * width + x] {
                        total += 1
                        if inLines[y * width + x] { inside += 1 }
                    }
                }
            }
            return total > 0 ? Double(inside) / Double(total) : 0
        }
        func cover(_ r: Region) -> Double {
            let bb = bounds(r)
            if bb[3] <= bb[1] || bb[2] <= bb[0] { return 0 }
            var n = 0
            for y in bb[1]..<bb[3] { for x in bb[0]..<bb[2] where inLines[y * width + x] { n += 1 } }
            return Double(n) / Double((bb[3] - bb[1]) * (bb[2] - bb[0]))
        }
        func wordy(_ r: Region) -> Bool {
            let inside = boxes.indices.filter { Geo.containsCenter(r.box, boxes[$0]) }
            let n = inside.filter { letters.isMatch(texts[$0]) }.count
            return !inside.isEmpty && Double(n) >= textPictureShare * Double(inside.count)
        }
        var weak = Set(pictures.filter { $0.score < assetMinScore })
        let text = pictures.filter { (share($0) >= textInk || cover($0) >= textCover) && wordy($0) }
        if text.isEmpty { return weak }
        weak.formUnion(pictures.filter { r in text.contains(r) || (share(r) >= textInk && text.contains { inside(r, $0) }) })
        return weak
    }

    static func inside(_ a: Region, _ b: Region) -> Bool {
        a.box[0] >= b.box[0] - 2 && a.box[1] >= b.box[1] - 2 && a.box[2] <= b.box[2] + 2 && a.box[3] <= b.box[3] + 2
    }

    /// Pictures, tables, formulas and ornaments (a region found twice is kept once, under its surer label).
    static func makeAssets(_ name: String, _ gray: Gray, _ width: Int, _ height: Int, _ regions: [Region], _ boxes: [[Double]],
                           _ texts: [String], _ texty: Set<Region>, _ tableModel: TableModel?) throws -> ([Asset], [String: [Int]]) {
        var kept: [Region] = []
        for r in regions.filter({ assetLabels.contains($0.label) && $0.score >= assetMinScore }).sortedBy({ -$0.score })
        where !kept.contains(where: { Geo.iou($0.box, r.box) > 0.6 }) {
            kept.append(r)
        }
        var assets: [Asset] = []
        var crops: [String: [Int]] = [:]
        for r in kept.sortedBy({ $0.box[1] }) {
            let b = r.box.map { Int($0) }
            let file = String(format: "%@_%02d_%@.png", name, assets.count, r.label)
            crops[file] = assetCropBox(b, width, height)
            let asset = Asset(label: r.label, box: b, file: file, score: ((r.score * 1000 + 0.5).rounded(.down)) / 1000, text: texty.contains(r))
            if r.label == "table" {
                let inside = boxes.indices.filter { Geo.containsCenter(b.d, boxes[$0]) }
                let found = try tableModel.flatMap {
                    TableModel.gridTable(try $0.cells(gray, b), inside.map { boxes[$0] }, inside.map { texts[$0] })
                }
                if let found {
                    asset.cells = found.rows
                    asset.spans = found.spans
                } else {
                    asset.cells = TableModel.cellsFromText(inside.map { boxes[$0] }, inside.map { texts[$0] })
                }
            }
            assets.append(asset)
        }
        return (assets, crops)
    }

    /// An asset's box with a 4-pixel margin, inside the page.
    static func assetCropBox(_ b: [Int], _ width: Int, _ height: Int) -> [Int] {
        [max(0, b[0] - 4), max(0, b[1] - 4), min(width, b[2] + 4), min(height, b[3] + 4)]
    }

    /// Each caption line goes to an asset just above or below it that overlaps it horizontally; with two or more
    /// assets of a kind, the side that gives more captions an asset wins.
    static func linkCaptions(_ assets: [Asset], _ lines: [Line], _ height: Int) {
        var captions = lines.indices.filter { lines[$0].role == .caption && !bareNumber.isMatch(lines[$0].text) }
        for label in Set(assets.map(\.label)).sorted() where label != "ornament" {
            let targets = assets.indices.filter { assets[$0].label == label }
            var links = captionLinks(captions, targets, assets, lines, height, "near")
            if targets.count >= 2 {
                let below = captionLinks(captions, targets, assets, lines, height, "below")
                let above = captionLinks(captions, targets, assets, lines, height, "above")
                if below.count != above.count { links = above.count > below.count ? above : below }
            }
            for (i, k) in links { assets[k].captionLines.append(i) }
            captions = captions.filter { i in !links.contains { $0.0 == i } }
        }
        for a in assets { a.captionLines = a.captionLines.sortedBy { lines[$0].box[1] } }
    }

    static func captionLinks(_ captions: [Int], _ targets: [Int], _ assets: [Asset], _ lines: [Line], _ height: Int,
                             _ side: String) -> [(Int, Int)] {
        var out: [(Int, Int)] = []
        let slack = 0.01 * Double(height)  // a caption box may touch the asset's edge
        for i in captions {
            let b = lines[i].box
            var best: (gap: Int, k: Int)? = nil
            for k in targets {
                let a = assets[k].box
                let under = b[1] - a[3]
                let over = a[1] - b[3]
                let gap = side == "below" ? under : side == "above" ? over : min(abs(under), abs(over))
                let overlap = min(b[2], a[2]) - max(b[0], a[0])
                if overlap > 0 && -slack < Double(gap) && Double(gap) < 0.12 * Double(height) && (best == nil || gap < best!.gap) {
                    best = (gap, k)
                }
            }
            if let best { out.append((i, best.k)) }
        }
        return out
    }
}
