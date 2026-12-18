import Foundation

// ProductCodeNormalizer の単体テスト。
// 実行: swiftc -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Scanner/OcrCodeExtractor.swift BarcodeSedori/Sources/Models/ProductCodeNormalizer.swift tests/ProductCodeNormalizerTests.swift -o /tmp/pcn && /tmp/pcn

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

@main
struct ProductCodeNormalizerTests {
    static func main() {
        let n = ProductCodeNormalizer.normalizeToEan13
        check(n("45990120") == "0000045990120", "EAN-8は00000付き13桁")
        check(n("45990121") == nil, "EAN-8のチェックデジット不正はnil")
        check(n("036000291452") == "0036000291452", "UPC-Aは先頭0付き13桁")
        check(n("036000291453") == nil, "UPC-Aのチェックデジット不正はnil")
        check(n("3121040086841") == "3121040086841", "有効な13桁はそのまま")
        check(n("3121040086842") == nil, "不正な13桁はnil")
        check(n("1234567") == nil, "7桁はnil")
        check(n("123456789012345") == nil, "15桁はnil")
        check(n("4599012a") == nil, "数字以外はnil")
        check(n("") == nil, "空はnil")
        if failures > 0 { print("FAILED: \(failures)"); exit(1) }
        print("ALL PASSED")
    }
}
