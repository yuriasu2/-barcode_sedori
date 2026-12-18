import Foundation

// OCRテキストからのISBN/JAN抽出(OcrCodeExtractor)の単体テスト。
// 実行: swiftc -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Scanner/OcrCodeExtractor.swift tests/OcrCodeExtractorTests.swift -o /tmp/oce && /tmp/oce

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

@main
struct OcrCodeExtractorTests {
    static func main() {
        let x = OcrCodeExtractor.extractCode(fromRaw:)
        check(x("3121040086841") == "3121040086841", "3始まり(ティファール)を採用")
        check(x("JAN 3121040086841 ティファール") == "3121040086841", "海外コードの前後に文字があっても採用")
        check(x("4901234567894") == "4901234567894", "4始まりは従来どおり採用")
        check(x("2000000000015") == nil, "2始まりは除外")
        check(x("1910000000018") == nil, "191始まりは除外")
        check(x("1923456789017") == nil, "192始まりは除外")
        check(x("9784567890120") == nil, "裸の978は不採用")
        check(x("ISBN9784567890120") == "9784567890120", "ISBN表記付き978は採用")
        check(x("ISBN978-4-567-89012-0") == "9784567890120", "ISBN+ハイフン付き978は採用")
        check(x("3121040086842") == nil, "チェックデジット不正は不採用")
        check(x("31210400868410") == nil, "14桁連続は不採用")
        check(x("531210400868410") == nil, "15桁連続(内部に有効13桁)は不採用")
        check(x("2000000000015/JAN3121040086841") == "3121040086841", "除外コードの後ろの有効コードを拾う")
        check(x("4580000000000/JAN3121040086841") == "3121040086841", "不正コードの後ろの有効コードを拾う")
        check(x("4-8-8-0-0-0-0") == nil, "桁不足は不採用")
        if failures > 0 { print("FAILED: \(failures)"); exit(1) }
        print("ALL PASSED")
    }
}
