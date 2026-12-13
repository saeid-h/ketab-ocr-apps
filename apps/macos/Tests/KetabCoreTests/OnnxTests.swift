import Foundation
import Testing
@testable import KetabCore

let repo = URL(fileURLWithPath: #filePath).deletingLastPathComponent().deletingLastPathComponent().deletingLastPathComponent()
    .deletingLastPathComponent().deletingLastPathComponent()
let cache = repo.appendingPathComponent("models/.cache")

@Test func readerLoadsAndHasAnAlphabet() throws {
    let session = try OnnxSession(model: Data(contentsOf: cache.appendingPathComponent("models/v10.onnx")))
    #expect(session.inputNames == ["image", "widths"])
    let alphabet = try #require(try session.metadata("alphabet"))
    #expect(alphabet.count > 100)
}
