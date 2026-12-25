import Foundation

// 無料のOCR枠(1日1回・商品が見つかったときだけ消費)を検証する単体テスト。
// ScanQuotaStoreはUserDefaultsを注入できるため、専用suiteで本番の値と分離する。
// 実行(iosディレクトリで): swiftc -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Store/ScanQuotaStore.swift tests/OcrQuotaTests.swift -o /tmp/oq && /tmp/oq

// ScanQuotaStore.swiftが参照する型の代役。本物は通信層一式に依存するため単体ではコンパイルできず、
// OCR枠の判定には使われないので最小限の形だけ用意する。
struct QuotaInfo {
    struct Limits { let baseDailyUnits: Int? }
    let limits: Limits?
    let unknown: Bool?
    let unlimited: Bool?
    let unitsRemaining: Int?
    let baseRemaining: Int?
    let adAvailable: Bool?
    let capReached: Bool?
}

final class APIClient: Sendable {
    static let shared = APIClient()
    func quota() async throws -> QuotaInfo? { nil }
}

@main
@MainActor
struct OcrQuotaTests {
    static var failures = 0
    static func check(_ cond: Bool, _ name: String) {
        if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
    }

    static func main() {
        func counts(_ isOcr: Bool, _ isPro: Bool, _ asin: String?) -> Bool {
            ScanQuotaStore.shouldCountOcrUse(isOcr: isOcr, isPro: isPro, asin: asin)
        }
        check(counts(true, false, "B000000000"), "OCR・無料・ASINありは数える")
        check(!counts(true, false, nil), "ASINがnilなら数えない")
        check(!counts(true, false, ""), "ASINが空文字なら数えない")
        check(!counts(true, true, "B000000000"), "Proは数えない")
        check(!counts(false, false, "B000000000"), "バーコード/手入力は数えない")
        check(ScanQuotaStore.freeOcrDailyLimit == 1, "無料のOCR上限は1日1回")

        let suite = "ocr-quota-test-\(UUID().uuidString)"
        let defaults = UserDefaults(suiteName: suite)!
        defer { defaults.removePersistentDomain(forName: suite) }
        let store = ScanQuotaStore(defaults: defaults)

        check(store.canUseOcrToday, "記録前は使える")
        store.recordOcrUse()
        check(store.ocrUsesToday == 1, "1件記録される")
        check(!store.canUseOcrToday, "1件記録した後は使えない")

        // 日付の切り替わりは、記録済みの日付を過去にして再現する(実際のキーは内部定数)。
        defaults.set("2000-01-01", forKey: "scanQuota.ocrDate")
        check(store.canUseOcrToday, "日付が変わると再び使える")
        store.recordOcrUse()
        check(store.ocrUsesToday == 1, "日付が変わった後は0から数え直す")

        print(failures == 0 ? "ALL PASSED" : "\(failures) FAILED")
        exit(failures == 0 ? 0 : 1)
    }
}
