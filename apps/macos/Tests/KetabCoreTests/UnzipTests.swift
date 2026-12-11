import Foundation
import Testing
@testable import KetabCore

/// The zip reader the apps unpack the book model pack with: zips from our own writer and from /usr/bin/zip.
@Test func unzipReadsStoredAndDeflatedEntries() throws {
    let dir = FileManager.default.temporaryDirectory.appendingPathComponent("ketab-unzip-\(UUID().uuidString)")
    try FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
    defer { try? FileManager.default.removeItem(at: dir) }
    var big = Data(count: 3_000_000)  // larger than one chunk, compressible
    for i in big.indices { big[i] = UInt8((i / 7) % 251) }
    let small = Data("کتاب OCR".utf8)

    let z = Zip()
    z.put("book/a.bin", big)
    z.put("b.txt", small, stored: true)
    let ours = dir.appendingPathComponent("ours.zip")
    try z.finish().write(to: ours)

    try big.write(to: dir.appendingPathComponent("a.bin"))
    try small.write(to: dir.appendingPathComponent("b.txt"))
    let p = Process()
    p.executableURL = URL(fileURLWithPath: "/usr/bin/zip")
    p.currentDirectoryURL = dir
    p.arguments = ["-q", "-X", "system.zip", "a.bin", "-0", "b.txt"]
    try p.run()
    p.waitUntilExit()

    for (file, names) in [(ours, ["book/a.bin", "b.txt"]), (dir.appendingPathComponent("system.zip"), ["a.bin", "b.txt"])] {
        let entries = try Unzip.entries(file)
        #expect(entries.map(\.name) == names)
        for (entry, want) in zip(entries, [big, small]) {
            let out = dir.appendingPathComponent("out-\(UUID().uuidString)")
            try Unzip.extract(file, entry, to: out)
            #expect(try Data(contentsOf: out) == want, Comment(rawValue: "\(file.lastPathComponent) \(entry.name)"))
        }
    }
}
