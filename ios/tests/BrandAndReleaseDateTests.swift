import Foundation

// 発売日の整形(ReleaseDateText)と、ブランド名の引き継ぎ・旧データ(brandキー無し)の読み込みの単体テスト。
// 実行: swiftc -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache ios/BarcodeSedori/Sources/Models/ReleaseDateText.swift ios/BarcodeSedori/Sources/Models/SearchModels.swift ios/BarcodeSedori/Sources/Models/ScanHistoryItem.swift ios/BarcodeSedori/Sources/Models/PurchaseListItem.swift ios/BarcodeSedori/Sources/Models/PriceSnapshot.swift ios/BarcodeSedori/Sources/Models/OffersModels.swift ios/BarcodeSedori/Sources/Models/ListingModels.swift ios/tests/BrandAndReleaseDateTests.swift -o /tmp/br && /tmp/br

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

func decode<T: Decodable>(_ type: T.Type, _ json: String) -> T? {
    let decoder = JSONDecoder()
    decoder.dateDecodingStrategy = .iso8601
    return try? decoder.decode(type, from: Data(json.utf8))
}

@main
struct BrandAndReleaseDateTests {
    static func main() {
        let cases: [(String?, String)] = [
            ("2025-06-07", "2025/6/7"),
            ("2025-12-31T23:00:00Z", "2025/12/31"),
            ("2025-01-01T00:00:00+09:00", "2025/1/1"),
            ("2025-06-07 12:00", "2025/6/7"),
            ("2025-06", "2025/6"),
            ("2025", "2025"),
            (nil, "-"), ("", "-"), ("abc", "-"), ("25-06-07", "-"), ("2025-13-01", "-"),
            ("2025-06-32", "-"), ("2025--07", "-"), ("2025-06-07-01", "-"), ("2025/06/07", "-"),
        ]
        for (input, expected) in cases {
            check(ReleaseDateText.format(input) == expected, "発売日 \(input ?? "nil") → \(expected)")
        }

        // 旧データ(brandキー無し)
        let oldResult = #"{"codeType":"jan","asin":"A1"}"#
        check(decode(SearchResult.self, oldResult) != nil && decode(SearchResult.self, oldResult)?.brand == nil, "旧SearchResultを読める")
        let oldHistory = #"{"id":"00000000-0000-0000-0000-000000000001","scannedAt":"2026-01-01T00:00:00Z","scannedCode":"490","codeType":"jan"}"#
        check(decode(ScanHistoryItem.self, oldHistory) != nil && decode(ScanHistoryItem.self, oldHistory)?.brand == nil, "旧ScanHistoryItemを読める")
        let oldPurchase = #"{"id":"00000000-0000-0000-0000-000000000002","addedAt":"2026-01-01T00:00:00Z","asin":"A1","isListed":false}"#
        check(decode(PurchaseListItem.self, oldPurchase) != nil && decode(PurchaseListItem.self, oldPurchase)?.brand == nil, "旧PurchaseListItemを読める")

        // 検索結果 → 履歴・仕入れ下書き
        guard let result = decode(SearchResult.self, #"{"codeType":"jan","asin":"A1","brand":"ソニー"}"#) else {
            check(false, "brandを含む応答を読める"); exit(1)
        }
        check(result.brand == "ソニー", "brandを含む応答を読める")
        let history = ScanHistoryItem(scannedCode: "490", result: result)
        check(history.brand == "ソニー", "履歴へ引き継ぐ")
        check(PurchaseListItem(result: result, scannedCode: "490", offersResult: nil).brand == "ソニー", "仕入れ下書きへ引き継ぐ")
        let encoded = try? JSONEncoder().encode(history)
        check(encoded.flatMap { try? JSONDecoder().decode(ScanHistoryItem.self, from: $0) }?.brand == "ソニー", "履歴の保存と読み込みでbrandが残る")

        if failures > 0 { print("\(failures) failures"); exit(1) }
        print("ALL PASSED")
    }
}
