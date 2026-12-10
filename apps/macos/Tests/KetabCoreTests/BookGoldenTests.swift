import Foundation
import Testing
@testable import KetabCore

/// Book mode against the Python reference (samples/expected/book, written by `uv run scripts/make_golden.py`): every
/// page of samples/book/test_book.pdf analysed and compared line by line (found, text, role, reading order), then the
/// Markdown of the whole book. The same test as the Android and Windows ports' BookGoldenTest.
@Test func bookMatchesPython() throws {
    let samples = repo.appendingPathComponent("samples")
    let models = try BookModels(folder: cache)
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent("ketab-book-golden-\(UUID().uuidString)")
    defer { try? FileManager.default.removeItem(at: dir) }
    let job = BookJob(dir: dir, stem: "test_book")
    var report = ""
    var lines = 0, found = 0, sameText = 0, sameRole = 0, orderSteps = 0, sameSteps = 0
    let pdf = try PdfDocument(url: samples.appendingPathComponent("book/test_book.pdf"))
    let indices = Array(0..<pdf.pageCount)
    for index in indices {
        let started = Date()
        let page = try job.analyze(models, pdf, index, pdfName: "samples/book/test_book.pdf")
        let want = try Page.load(samples.appendingPathComponent("expected/book/\(page.name).json"))
        report += String(format: "\n%@: %d lines (python %d), %.1f s\n", page.name, page.lines.count, want.lines.count,
                         Date().timeIntervalSince(started))
        // match each expected line to the found line it overlaps most
        let match: [Int?] = want.lines.map { w in
            guard !page.lines.isEmpty else { return nil }
            var best = 0
            for i in page.lines.indices where Geo.iou(w.box.d, page.lines[i].box.d) > Geo.iou(w.box.d, page.lines[best].box.d) { best = i }
            return Geo.iou(w.box.d, page.lines[best].box.d) > 0.5 ? best : nil
        }
        for (k, w) in want.lines.enumerated() {
            lines += 1
            guard let m = match[k] else {
                report += "  missing: \(w.role.rawValue) '\(w.text)'\n"
                continue
            }
            found += 1
            let got = page.lines[m]
            if got.text == w.text { sameText += 1 } else { report += "  text: '\(w.text)' -> '\(got.text)'\n" }
            if got.role == w.role { sameRole += 1 } else { report += "  role: '\(w.text)' \(w.role.rawValue) -> \(got.role.rawValue)\n" }
        }
        let mapped = want.order.compactMap { match[$0] }
        var position: [Int: Int] = [:]
        for (k, i) in page.order.enumerated() { position[i] = k }
        var k = 0
        while k + 1 < mapped.count {
            orderSteps += 1
            if (position[mapped[k + 1]] ?? -1) == (position[mapped[k]] ?? -2) + 1 { sameSteps += 1 }
            k += 1
        }
        if page.pairs.count != want.pairs.count { report += "  couplets: \(want.pairs.count) -> \(page.pairs.count)\n" }
        let labels = page.assets.map(\.label).joined(separator: ",")
        let wantLabels = want.assets.map(\.label).joined(separator: ",")
        if labels != wantLabels { report += "  assets: [\(wantLabels)] -> [\(labels)]\n" }
    }
    let written = try job.write(indices, title: "گلستان", formats: Set(BookFormat.allCases), pdf: pdf, output: dir.appendingPathComponent("out"))
    let markdown = try String(contentsOf: written[.markdown]!, encoding: .utf8)
    let wantMd = try String(contentsOf: samples.appendingPathComponent("expected/book/book.md"), encoding: .utf8)
    let similarity = SequenceMatcher(String(wantMd.prefix(4000)), String(markdown.prefix(4000))).ratio()
    let sizes = written.values.map { "\($0.lastPathComponent) \((try? FileManager.default.attributesOfItem(atPath: $0.path)[.size]) ?? 0)" }
    report += String(format: "\nmarkdown similarity %.3f; files ", similarity) + sizes.sorted().joined(separator: ", ") + "\n"
    let markdownSame = markdown == wantMd
    if !markdownSame { report += "---- markdown\n\(markdown)\n---- expected\n\(wantMd)\n" }
    report = "lines \(found)/\(lines) found, text \(sameText), roles \(sameRole), order steps \(sameSteps)/\(orderSteps)" + report
    print(report)
    // the same lines, text, roles and order as Python, and the same Markdown; a little room for the reader's text
    #expect(found == lines && sameRole == found && Double(sameText) >= 0.98 * Double(found) && sameSteps == orderSteps && markdownSame,
            Comment(rawValue: report))
}
