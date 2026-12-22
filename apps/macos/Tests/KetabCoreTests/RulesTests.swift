import Testing
@testable import KetabCore

/// The reading order of side-by-side lines: ketab-ocr 1.8.1's own cases (tests/book/test_rules.py).
struct RulesTests {
    private func order(_ boxes: [[Double]], _ texts: [String], code: [Int] = []) -> [Int] {
        let hints = Dictionary(uniqueKeysWithValues: code.map { ($0, Role.code) })
        return Rules.run(boxes, texts, 1000, 1400, hints, []).order
    }

    @Test func halvesOnOneRowReadRightFirst() {
        let boxes: [[Double]] = [
            [100, 100, 900, 124], [550, 151, 850, 175], [150, 150, 450, 174], [100, 200, 900, 224],
        ]
        let texts = ["سطر اول نثر", "نیمهٔ راست", "نیمهٔ چپ", "سطر بعد"]
        #expect(order(boxes, texts) == [0, 1, 2, 3])
    }

    @Test func twoColumnsUnderASpanningLine() {
        let boxes: [[Double]] = [
            [100, 100, 900, 124], [550, 151, 900, 175], [100, 150, 450, 174], [550, 201, 900, 225],
            [100, 200, 450, 224], [550, 251, 900, 275], [100, 250, 450, 274], [550, 301, 900, 325],
            [100, 300, 450, 324], [550, 351, 900, 375], [100, 350, 450, 374], [550, 401, 900, 425],
            [100, 400, 450, 424], [550, 451, 900, 475], [100, 450, 450, 474],
        ]
        let texts = ["عنوان سرتاسری", "این کتاب", "در سال", "چاپ شد و", "به دست", "خوانندگان", "رسید که", "و بعد", "از آن", "نیز", "بارها", "دوباره", "به چاپ", "رسید تا", "امروز"]
        #expect(order(boxes, texts) == [0, 1, 3, 5, 7, 9, 11, 13, 2, 4, 6, 8, 10, 12, 14])
    }

    @Test func codeKeepsItsOrder() {
        let boxes: [[Double]] = [
            [100, 100, 900, 124], [100, 150, 400, 174], [600, 151, 900, 175], [100, 200, 900, 224],
        ]
        let texts = ["سطر اول نثر", "x = load(path)", "# cached", "سطر بعد"]
        #expect(order(boxes, texts, code: [1, 2]) == [0, 1, 2, 3])
    }

    @Test func latinRowKeepsItsOrder() {
        let boxes: [[Double]] = [
            [100, 100, 900, 124], [100, 150, 400, 174], [600, 151, 900, 175], [100, 200, 900, 224],
        ]
        let texts = ["سطر اول نثر", "Golestan,", "Saadi", "سطر بعد"]
        #expect(order(boxes, texts) == [0, 1, 2, 3])
    }

    @Test func labelBesideAFormula() {
        let boxes: [[Double]] = [
            [100, 100, 900, 124], [100, 150, 400, 174], [600, 151, 900, 175], [100, 200, 900, 224],
        ]
        let texts = ["سطر اول نثر", "2*2 = 4", "مثال :", "سطر بعد"]
        #expect(order(boxes, texts) == [0, 2, 1, 3])
    }

    @Test func equationNumber() {
        let boxes: [[Double]] = [
            [100, 100, 900, 124], [100, 150, 400, 174], [600, 151, 900, 175], [100, 200, 900, 224],
        ]
        let texts = ["سطر اول نثر", "E = mc2", "(۵-۳)", "سطر بعد"]
        #expect(order(boxes, texts) == [0, 2, 1, 3])
    }
}
