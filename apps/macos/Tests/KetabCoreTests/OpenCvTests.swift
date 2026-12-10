// The Swift rewrites of OpenCV's operations against cv2's own output (Fixtures/opencv.json, made by
// tools/opencv_fixtures.py with the cv2 that ketab-ocr installs).
import Foundation
import Testing
@testable import KetabCore

nonisolated(unsafe) private let fixtures: [String: [[String: Any]]] = {
    let url = URL(fileURLWithPath: #filePath).deletingLastPathComponent().appendingPathComponent("Fixtures/opencv.json")
    let json = try! JSONSerialization.jsonObject(with: Data(contentsOf: url)) as! [String: Any]
    return json["cases"] as! [String: [[String: Any]]]
}()

private func gray(_ any: Any?) -> Gray {
    let d = any as! [String: Any]
    return Gray(width: d["w"] as! Int, height: d["h"] as! Int, pixels: [UInt8](Data(base64Encoded: d["b64"] as! String)!))
}

/// Pixels that differ, and the largest difference.
private func compare(_ a: Gray, _ b: Gray) -> (count: Int, worst: Int) {
    guard a.width == b.width && a.height == b.height else { return (Int.max, Int.max) }
    var n = 0, worst = 0
    for i in a.pixels.indices where a.pixels[i] != b.pixels[i] {
        n += 1
        worst = max(worst, abs(Int(a.pixels[i]) - Int(b.pixels[i])))
    }
    return (n, worst)
}

@Test func resizeEqualsOpenCv() {
    var failures: [String] = []
    for c in fixtures["resize"]! {
        let src = gray(c["src"]), want = gray(c["dst"])
        let mode: Interpolation = ["linear": .linear, "cubic": .cubic, "area": .area][c["mode"] as! String]!
        let (n, worst) = compare(src.resized(width: want.width, height: want.height, mode), want)
        // cv2 on Apple silicon hands 8-bit linear resizing to the Carotene HAL, which rounds a little differently from
        // OpenCV's own code (what cv2 runs elsewhere, and what Gray follows); it only shrinks images for the line
        // finder, whose boxes the golden tests compare within 3 pixels
        if mode == .linear && worst <= 1 { continue }
        if n > 0 { failures.append("\(c["mode"]!) \(src.width)x\(src.height) -> \(want.width)x\(want.height): \(n) pixels, up to \(worst)") }
    }
    #expect(failures.isEmpty, Comment(rawValue: "\n" + failures.joined(separator: "\n")))
}

@Test func blurEqualsOpenCv() {
    var failures: [String] = []
    for c in fixtures["blur"]! {
        let src = gray(c["src"]), k = c["k"] as! Int
        let (n, worst) = compare(src.boxBlur(k), gray(c["dst"]))
        if n > 0 { failures.append("k=\(k) \(src.width)x\(src.height): \(n) pixels, up to \(worst)") }
    }
    #expect(failures.isEmpty, Comment(rawValue: "\n" + failures.joined(separator: "\n")))
}

@Test func medianEqualsOpenCv() {
    for c in fixtures["median"]! {
        #expect(compare(gray(c["src"]).median3(), gray(c["dst"])).count == 0)
    }
}

@Test func otsuEqualsOpenCv() {
    for c in fixtures["otsu"]! {
        #expect(gray(c["src"]).otsu() == c["t"] as! Double)
    }
}

@Test func closeEqualsOpenCv() {
    var failures: [String] = []
    for c in fixtures["close"]! {
        let src = gray(c["src"]), k = c["k"] as! Int
        let (n, worst) = compare(src.closeEllipse(k), gray(c["dst"]))
        if n > 0 { failures.append("k=\(k): \(n) pixels, up to \(worst)") }
    }
    #expect(failures.isEmpty, Comment(rawValue: "\n" + failures.joined(separator: "\n")))
}

@Test func contourRectanglesEqualOpenCv() {
    var failures: [String] = []
    for c in fixtures["contours"]! {
        let g = gray(c["src"])
        let mask = Mask(height: g.height, width: g.width, data: g.pixels.map { $0 > 0 })
        let mine = Contours.borders(mask).map { Contours.minAreaRect($0.points, hole: $0.hole) }
        let theirs = (c["rects"] as! [[String: Any]])
        // match each cv2 rectangle to one of ours with the same corners (any order), within 0.01 px
        func key(_ corners: [Point2]) -> [Double] {
            corners.map { Point2(($0.x * 100).rounded() / 100, ($0.y * 100).rounded() / 100) }
                .sorted { $0.x != $1.x ? $0.x < $1.x : $0.y < $1.y }.flatMap { [$0.x, $0.y] }
        }
        var left = mine.map { key($0.corners) }
        for r in theirs {
            let corners = (r["corners"] as! [[Double]]).map { Point2($0[0], $0[1]) }
            let k = key(corners)
            if let i = left.firstIndex(where: { zip($0, k).allSatisfy { abs($0 - $1) < 0.01 } }) {
                left.remove(at: i)
            } else {
                failures.append("\(g.width)x\(g.height): no match for \(k)")
            }
        }
        if !left.isEmpty { failures.append("\(g.width)x\(g.height): \(left.count) extra rectangles") }
    }
    #expect(failures.isEmpty, Comment(rawValue: "\n" + failures.prefix(20).joined(separator: "\n")))
}
