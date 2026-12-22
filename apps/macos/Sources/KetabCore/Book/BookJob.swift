// SPDX-License-Identifier: Apache-2.0
// Derived from iw4p/ketab-ocr src/ketab_ocr/book/convert.py (Apache-2.0, https://github.com/iw4p/ketab-ocr).
// Modified: ported from Python to Swift (by way of the C# port in apps/windows); pages are saved one by one so a
// conversion can stop and go on later. See NOTICE in the repository root.
import Foundation

/// The outputs book mode can write.
public enum BookFormat: String, CaseIterable, Sendable, Codable {
    case docx, epub, pdf, markdown, text

    public var file: String {
        switch self {
        case .docx: return "book.docx"
        case .epub: return "book.epub"
        case .pdf: return "searchable.pdf"
        case .markdown: return "book.md"
        case .text: return "book.txt"
        }
    }
}

/// One book conversion in a folder: `pages/<name>.json` for every analysed page and `assets/<file>.png` for its
/// pictures. A page already in `pages/` is not analysed again, so a stopped conversion goes on where it stopped.
public final class BookJob: @unchecked Sendable {
    public let dir: URL
    let stem: String
    var pagesDir: URL { dir.appendingPathComponent("pages") }
    var assetsDir: URL { dir.appendingPathComponent("assets") }

    public init(dir: URL, stem: String = "book") {
        self.dir = dir
        self.stem = stem
    }

    /// The page's name: `<stem>_p0003` for PDF page 3 (1-based).
    public func name(_ index: Int) -> String { String(format: "%@_p%04d", stem, index + 1) }

    func fileOf(_ index: Int) -> URL { pagesDir.appendingPathComponent("\(name(index)).json") }

    public func isDone(_ index: Int) -> Bool { FileManager.default.fileExists(atPath: fileOf(index).path) }

    /// Renders PDF page `index` (0-based), analyses it and saves it with its pictures.
    @discardableResult
    public func analyze(_ models: BookModels, _ pdf: PdfDocument, _ index: Int, pdfName: String) throws -> Page {
        let (image, scale) = try pdf.render(index)
        let result = try Analyze.analyzePage(models, name: name(index), gray: image.gray,
                                             source: Source(pdf: pdfName, index: index, scale: scale, hasText: false, scan: true))
        let fm = FileManager.default
        try fm.createDirectory(at: assetsDir, withIntermediateDirectories: true)
        for (file, b) in result.crops {
            try image.crop(x0: b[0], y0: b[1], x1: b[2], y1: b[3]).png().write(to: assetsDir.appendingPathComponent(file))
        }
        try save(index, result.page)
        return result.page
    }

    private func save(_ index: Int, _ page: Page) throws {
        try FileManager.default.createDirectory(at: pagesDir, withIntermediateDirectories: true)
        try page.json().write(to: fileOf(index), options: .atomic)  // only a whole page counts as done
    }

    /// The lines of analysed page `index` the user should look at (indices into its lines), in reading order.
    public func unsure(_ index: Int) throws -> [Int] {
        let page = try load(index)
        return page.order.filter { page.lines[$0].unsure }
    }

    /// The user looked at line `line` of page `index`: its text, corrected or not, goes into every file written from now.
    public func check(_ index: Int, line: Int, text: String) throws {
        let page = try load(index)
        page.lines[line].check(text)
        try save(index, page)
    }

    public func load(_ index: Int) throws -> Page { try Page.load(fileOf(index)) }

    func asset(_ src: String) -> Data? { try? Data(contentsOf: dir.appendingPathComponent(src)) }

    /// The book from the analysed pages (0-based, in order) into `output`: one file per format. The searchable PDF
    /// draws each page again from `pdf`.
    @discardableResult
    public func write(_ indices: [Int], title: String, formats: Set<BookFormat>, pdf: PdfDocument, output: URL,
                      onPdfPage: ((Int) -> Void)? = nil) throws -> [BookFormat: URL] {
        let pages = try indices.map(load)
        try FileManager.default.createDirectory(at: output, withIntermediateDirectories: true)
        var written: [BookFormat: URL] = [:]
        if formats.contains(.pdf) {
            // before the book-level fixes: the text layer needs only lines, order and boxes
            let file = output.appendingPathComponent(BookFormat.pdf.file)
            let searchable = try SearchablePdf(url: file)
            for (k, page) in pages.enumerated() {
                try autoreleasepool {
                    let (image, scale) = try pdf.render(page.source!.index)
                    searchable.addPage(jpeg: image.jpeg(quality: 0.8), width: image.width, height: image.height, scale: scale, page: page)
                }
                onPdfPage?(k)
            }
            try searchable.close()
            written[.pdf] = file
        }
        let book = BookText.of(pages, title: title)
        for format in BookFormat.allCases where formats.contains(format) && format != .pdf {
            let file = output.appendingPathComponent(format.file)
            switch format {
            case .docx: try Docx.data(book, image: asset).write(to: file)
            case .epub:
                let used = Set(pages.flatMap { $0.assets.map(\.file) }).sorted()
                var assets: [String: Data] = [:]
                for name in used { if let d = asset("assets/\(name)") { assets[name] = d } }
                try Epub.data(book, assets: assets).write(to: file)
            case .markdown: try Data(Markdown.of(book).utf8).write(to: file)
            case .text: try Data(Markdown.text(book).utf8).write(to: file)
            case .pdf: break
            }
            written[format] = file
        }
        return written
    }
}
