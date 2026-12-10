// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/ocr.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the Kotlin port in apps/android). See NOTICE in the repository root.
import Foundation

/// One image's result: text in logical (reading) order, as printed left to right, and the mean letter confidence.
public struct Recognition: Sendable, Equatable {
    public let text: String
    public let visual: String
    public let confidence: Float
    public static let empty = Recognition(text: "", visual: "", confidence: 0)
}

/// One line read from an image, and where it is in that image (pixels).
public struct ReadLine: Sendable {
    public let recognition: Recognition
    public let left: Int, top: Int, right: Int, bottom: Int
}

/// Persian OCR for printed text lines: the Swift counterpart of ketab-ocr's `KetabOCR` with its line finder.
///
/// An image holding several lines one above the other is read line by line (lines joined with "\n"); `split = false`
/// reads it as one line; `crop = false` uses the image exactly as given.
public final class KetabOcr: @unchecked Sendable {
    static let defaultLineHeight = 48  // used when a model does not say which line height it reads
    static let batchPixels = 64 * 1024
    static let padRight = 16  // blank columns after each line, as the model saw in training

    let session: OnnxSession
    public let finder: LineFinder?
    public let alphabet: [String]
    public let lineHeight: Int

    public init(reader: Data, lines: Data?, threads: Int = 0) throws {
        session = try OnnxSession(model: reader, threads: threads)
        finder = try lines.map { LineFinder(session: try OnnxSession(model: $0, threads: threads)) }
        guard let json = try session.metadata("alphabet")?.data(using: .utf8),
              let alphabet = try JSONSerialization.jsonObject(with: json) as? [String] else {
            throw OnnxError(description: "the reader model has no alphabet")
        }
        self.alphabet = alphabet
        lineHeight = try session.metadata("line_height").flatMap { Int($0) } ?? Self.defaultLineHeight
    }

    public func read(_ gray: Gray, crop: Bool = true, split: Bool = true) throws -> Recognition {
        try recognize([gray], crop: crop, split: split)[0]
    }

    /// The image's lines one by one, with their places, top to bottom; lines with no text are left out.
    public func readLines(_ gray: Gray) throws -> [ReadLine] {
        let crops = try Preprocess.lineCropsWithBoxes(gray, split: true, finder: finder.map { f in { try f.detect($0) } })
        let lines = try recognizeLines(crops.map { Preprocess.scaleToHeight($0.0, lineHeight: lineHeight) })
        return crops.indices.filter { !lines[$0].text.isEmpty }.map { i in
            let r = crops[i].1
            return ReadLine(recognition: lines[i], left: r.x, top: r.y, right: r.x + r.width, bottom: r.y + r.height)
        }
    }

    /// A whole page: its lines found by the line finder, read, and put in reading order (columns, right to left) by
    /// the book rules. Lines with no text are left out; without lines found, as `readLines`.
    public func readPage(_ gray: Gray) throws -> [ReadLine] {
        let found = try detectLines(gray)
        if found.isEmpty { return try readLines(gray) }
        let boxes = found.map { [$0.x0, $0.y0, $0.x1, $0.y1] }
        let reads = try recognize(boxes.map { Analyze.lineCrop(gray, $0) }, crop: true, split: false)
        let texts = reads.map(\.text)
        let order = Rules.run(boxes, texts, Double(gray.width), Double(gray.height), [:], []).order
        let inOrder = Set(order)
        return (order + boxes.indices.filter { !inOrder.contains($0) }).filter { !texts[$0].isEmpty }.map { i in
            ReadLine(recognition: reads[i], left: Int(boxes[i][0]), top: Int(boxes[i][1]), right: Int(boxes[i][2]), bottom: Int(boxes[i][3]))
        }
    }

    /// The line crops an image is cut into (what `recognize` reads), for display and tests.
    public func crops(_ gray: Gray, split: Bool = true) throws -> [Gray] {
        try Preprocess.lineCrops(gray, split: split, finder: split ? finder.map { f in { try f.detect($0) } } : nil)
    }

    public func detectLines(_ gray: Gray) throws -> [Box] { try finder?.detect(gray) ?? [] }

    public func recognize(_ grays: [Gray], crop: Bool = true, split: Bool = true) throws -> [Recognition] {
        var groups: [Range<Int>] = []
        var inputs: [([Float], Int)] = []
        for gray in grays {
            let crops = crop ? try crops(gray, split: split) : [gray]
            groups.append(inputs.count..<(inputs.count + crops.count))
            inputs += crops.map { Preprocess.scaleToHeight($0, lineHeight: lineHeight) }
        }
        let lines = try recognizeLines(inputs)
        return groups.map { g in
            let parts = g.map { lines[$0] }.filter { !$0.text.isEmpty }
            if g.count == 1 { return lines[g.lowerBound] }
            if parts.isEmpty { return .empty }
            let confidence = Float(parts.map { Double($0.confidence) }.reduce(0, +) / Double(parts.count))
            return Recognition(text: parts.map(\.text).joined(separator: "\n"),
                               visual: parts.map(\.visual).joined(separator: "\n"), confidence: confidence)
        }
    }

    func recognizeLines(_ inputs: [([Float], Int)]) throws -> [Recognition] {
        var results = [Recognition](repeating: .empty, count: inputs.count)
        for batch in Self.batches(inputs.map(\.1)) {
            let width = (batch.map { inputs[$0].1 }.max()! + Self.padRight + 3) / 4 * 4
            var x = [Float](repeating: 0, count: batch.count * lineHeight * width)
            for (row, i) in batch.enumerated() {
                let (pixels, w) = inputs[i]
                for y in 0..<lineHeight {
                    let dst = (row * lineHeight + y) * width
                    for c in 0..<w { x[dst + c] = pixels[y * w + c] }
                }
            }
            let widths = batch.map { Int64(inputs[$0].1) }
            let out = try session.run([
                ("image", .float(x, [Int64(batch.count), 1, Int64(lineHeight), Int64(width)])),
                ("widths", .int64(widths, [Int64(batch.count)])),
            ])
            let frames = out[0].shape[1]
            let classes = out[0].shape[2]
            let lengths = out[1].int64s
            for (row, i) in batch.enumerated() {
                let (raw, confidences) = Ctc.decode(out[0].floats, offset: row * frames * classes, frames: Int(lengths[row]),
                                                    classes: classes, alphabet: alphabet)
                let visual = raw.trimmingCharacters(in: .pythonWhitespace)
                let confidence = confidences.isEmpty ? 0 : Float(confidences.map(Double.init).reduce(0, +) / Double(confidences.count))
                results[i] = Recognition(text: Bidi.logicalFromVisual(visual).trimmingCharacters(in: .pythonWhitespace),
                                         visual: visual, confidence: confidence)
            }
        }
        return results
    }

    /// Indices grouped by similar width, each group at most `batchPixels` wide in total.
    static func batches(_ widths: [Int]) -> [[Int]] {
        let order = stableSorted(Array(widths.indices)) { widths[$0] }
        var out: [[Int]] = []
        var start = 0
        while start < order.count {
            var end = start + 1
            while end < order.count && (end - start + 1) * widths[order[end]] <= batchPixels { end += 1 }
            out.append(Array(order[start..<end]))
            start = end
        }
        return out
    }
}

extension CharacterSet {
    /// What Python's `str.strip()` removes (Kotlin's `trim()` is close to it): Unicode white space, without ZWNJ and
    /// other format characters.
    static let pythonWhitespace = CharacterSet.whitespacesAndNewlines
        .union(CharacterSet(charactersIn: "\u{1C}\u{1D}\u{1E}\u{1F}"))
}
