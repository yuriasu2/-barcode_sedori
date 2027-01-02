import Foundation

// 検索タブの粗利計算(GrossProfit)とfeeTableのデコードの単体テスト。
// 実行: swiftc -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Models/GrossProfit.swift BarcodeSedori/Sources/Models/SearchModels.swift BarcodeSedori/Sources/Models/OffersModels.swift BarcodeSedori/Sources/Models/ListingModels.swift tests/GrossProfitTests.swift -o /tmp/gp && /tmp/gp

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

@main
struct GrossProfitTests {
    static func main() {
        let table = [
            FeeEntry(landed: 1700, fbm: 442, fba: 760, estimated: false),
            FeeEntry(landed: 900, fbm: 300, fba: nil, estimated: true),
            FeeEntry(landed: 200, fbm: 320, fba: 700, estimated: false),
        ]
        func calc(_ landed: Int?, _ useFba: Bool) -> GrossProfit? {
            GrossProfit.calculate(landed: landed, feeTable: table, useFba: useFba)
        }

        check(calc(1700, false) == GrossProfit(amount: 1258, isEstimated: false, excludesFba: false), "自己発送")
        check(calc(1700, true) == GrossProfit(amount: 940, isEstimated: false, excludesFba: false), "FBA")
        check(calc(900, true) == GrossProfit(amount: 600, isEstimated: true, excludesFba: true), "fba nullはfbmで計算してFBA別")
        check(calc(900, false) == GrossProfit(amount: 600, isEstimated: true, excludesFba: false), "自己発送はFBA別を立てない")
        check(calc(1701, false) == nil, "一致なし")
        check(calc(nil, false) == nil, "価格なし")
        check(GrossProfit.calculate(landed: 1700, feeTable: nil, useFba: false) == nil, "表なし")
        check(GrossProfit.calculate(landed: 1700, feeTable: [], useFba: true) == nil, "空の表")

        check(calc(1700, false)?.displayText == "粗利 1,258円", "通常の表示")
        check(calc(900, false)?.displayText == "粗利 約600円", "概算の表示")
        check(calc(200, false)?.displayText == "粗利 -120円", "赤字の表示")
        func text(_ amount: Int, estimated: Bool = false) -> String {
            GrossProfit(amount: amount, isEstimated: estimated, excludesFba: false).displayText
        }
        check(text(-120, estimated: true) == "粗利 約-120円", "概算の赤字")
        check(text(0) == "粗利 0円", "0円")
        check(text(999) == "粗利 999円", "3桁は区切らない")
        check(text(1005) == "粗利 1,005円", "4桁")
        check(text(-1005) == "粗利 -1,005円", "4桁の赤字")
        check(text(123456) == "粗利 123,456円", "6桁")
        check(text(1234567) == "粗利 1,234,567円", "7桁")

        func decode(_ json: String) -> ProfitInputs? {
            try? JSONDecoder().decode(ProfitInputs.self, from: Data(json.utf8))
        }
        let old = decode(#"{"listPrice":1500,"sellerCounts":{"new":19,"used":69}}"#)
        check(old != nil && old?.feeTable == nil, "feeTableキー無しもデコードできる")
        let current = decode(#"{"feeTable":[{"landed":1700,"fbm":442,"fba":760,"estimated":false},{"landed":900,"fbm":300,"fba":null,"estimated":true}]}"#)
        check(current?.feeTable == Array(table.prefix(2)), "feeTableのデコード(fba null含む)")

        func fbaFee(_ entries: [FeeEntry]?) -> Int? {
            ProfitInputs(listPrice: nil, sellerCounts: nil, breakEven: nil, feeTable: entries).fbaFee
        }
        let noFba = FeeEntry(landed: 900, fbm: 300, fba: nil, estimated: true)
        check(fbaFee(table) == 318, "FBA手数料はfbaとfbmの差")
        check(fbaFee([noFba, noFba]) == nil, "fbaが全部nullならnil")
        check(fbaFee(nil) == nil, "feeTableなしはnil")
        check(fbaFee([noFba, table[0]]) == 318, "先頭がnullなら次の行を使う")
        check(fbaFee([FeeEntry(landed: 900, fbm: 300, fba: 300, estimated: false)]) == nil, "差が0ならnil")

        if failures > 0 { print("\(failures) failure(s)"); exit(1) }
        print("ALL PASS")
    }
}
