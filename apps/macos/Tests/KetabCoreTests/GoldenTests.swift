import Foundation
import Testing
@testable import KetabCore

/// The Swift port against the Python reference (samples/expected/reference.json and samples/golden/, written by
/// `uv run scripts/make_golden.py`): every step of every sample image. All differences are collected and reported
/// together. Tolerances as in the Android and Windows golden tests.
@Suite(.serialized) struct GoldenTests {
    static let samples = repo.appendingPathComponent("samples")
    nonisolated(unsafe) static let reference: [String: [String: Any]] = {
        let url = samples.appendingPathComponent("expected/reference.json")
        let json = try! JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
        return json["images"] as! [String: [String: Any]]
    }()
    static let withFinder = try! KetabOcr(reader: Data(contentsOf: cache.appendingPathComponent("models/v10.onnx")),
                                          lines: Data(contentsOf: cache.appendingPathComponent("book/lines.onnx")))
    static let plain = try! KetabOcr(reader: Data(contentsOf: cache.appendingPathComponent("models/v10.onnx")), lines: nil)

    func gray(_ path: String) throws -> Gray { try Gray(contentsOf: Self.samples.appendingPathComponent(path)) }
    var names: [String] { Self.reference.keys.sorted() }
    func stem(_ name: String) -> String { (name.split(separator: "/").last.map(String.init) ?? name).components(separatedBy: ".").dropLast().joined(separator: ".") }

    func check(_ failures: [String]) { #expect(failures.isEmpty, Comment(rawValue: "\n" + failures.joined(separator: "\n"))) }

    @Test func contrastMatchesPython() throws {
        var failures: [String] = []
        for name in names {
            let g = try gray(name)
            for (file, gentle) in [("contrast.png", false), ("contrast_gentle.png", true)] {
                let expected = try gray("golden/\(stem(name))/\(file)")
                let diff = Preprocess.normalizeContrast(g, gentle: gentle).meanAbsDiff(expected)
                if diff > 0.5 { failures.append("\(name) \(file): mean difference \(diff)") }
            }
        }
        check(failures)
    }

    @Test func lineFinderBoxesMatchPython() throws {
        var failures: [String] = []
        let order: ([Double], [Double]) -> Bool = { $0[1] != $1[1] ? $0[1] < $1[1] : $0[0] < $1[0] }
        for name in names {
            let expected = (Self.reference[name]!["finder_boxes"] as! [[Double]]).sorted(by: order)
            let actual = try Self.withFinder.detectLines(Preprocess.normalizeContrast(gray(name)))
                .map { [$0.x0, $0.y0, $0.x1, $0.y1] }.sorted(by: order)
            if expected.count != actual.count {
                failures.append("\(name): \(actual.count) boxes, Python \(expected.count)")
                continue
            }
            for (e, a) in zip(expected, actual) where (0..<4).contains(where: { abs(e[$0] - a[$0]) > 3 }) {
                failures.append("\(name): box \(a) vs Python \(e)")
            }
        }
        check(failures)
    }

    @Test func lineCropsMatchPython() throws {
        var failures: [String] = []
        for name in names {
            let crops = try Self.withFinder.crops(gray(name))
            let dir = Self.samples.appendingPathComponent("golden/\(stem(name))")
            let expected = try FileManager.default.contentsOfDirectory(atPath: dir.path).filter { $0.hasPrefix("crop_") }.sorted()
            if crops.count != expected.count {
                failures.append("\(name): \(crops.count) crops, Python \(expected.count)")
                continue
            }
            for (crop, file) in zip(crops, expected) {
                let e = try gray("golden/\(stem(name))/\(file)")
                if abs(crop.height - e.height) > 2 || abs(crop.width - e.width) > 2 {
                    failures.append("\(name) \(file): \(crop.width)x\(crop.height) vs Python \(e.width)x\(e.height)")
                }
            }
        }
        check(failures)
    }

    @Test func textMatchesPython() throws {
        var failures: [String] = []
        for name in names {
            for (mode, ocr) in [("finder", Self.withFinder), ("plain", Self.plain)] {
                let expected = (Self.reference[name]![mode] as! [String: Any])["text"] as! String
                let actual = try ocr.recognize([gray(name)])[0].text
                if actual != expected { failures.append("\(name) (\(mode)):\n  got      \(actual)\n  expected \(expected)") }
            }
        }
        check(failures)
    }
}
