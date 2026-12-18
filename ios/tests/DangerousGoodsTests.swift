import Foundation

// FBA出品の危険物・電池の既定値決め(DangerousGoodsDeclaration)の単体テスト。
// 実行: swiftc -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Models/ListingModels.swift BarcodeSedori/Sources/Models/OffersModels.swift tests/DangerousGoodsTests.swift -o /tmp/dg && /tmp/dg

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

@main
struct DangerousGoodsTests {
    static func main() {
        check(DangerousGoodsDeclaration.defaults(from: nil) == .none, "取得失敗は既定なし")
        let unknown = DangerousGoodsInfo(batteriesRequired: nil, hazmat: nil, productType: nil, caution: false)
        check(DangerousGoodsDeclaration.defaults(from: unknown) == .none, "情報なしは既定なし")
        let battery = DangerousGoodsInfo(batteriesRequired: true, hazmat: "not_applicable", productType: "HEADPHONES", caution: false)
        let d1 = DangerousGoodsDeclaration.defaults(from: battery)
        check(d1.batteries == "required" && d1.hazmat == "none" && d1.hasDangerousGoods, "電池ありは既定あり")
        let hz = DangerousGoodsInfo(batteriesRequired: false, hazmat: "applicable", productType: nil, caution: false)
        check(DangerousGoodsDeclaration.defaults(from: hz).hazmat == "applicable", "危険物該当は既定あり")
        check(DangerousGoodsDeclaration(hazmat: nil, batteries: nil) == .none, "旧データnilはなし扱い")
        check(!DangerousGoodsDeclaration.none.hasDangerousGoods, "noneはブロックしない")
        check(DangerousGoodsDeclaration.shouldShowCaution(from: nil), "失敗時は注意を出す")
        check(!DangerousGoodsDeclaration.shouldShowCaution(from: battery), "caution=falseは出さない")
        check(DangerousGoodsDeclaration.shouldShowCaution(from: DangerousGoodsInfo(batteriesRequired: nil, hazmat: nil, productType: "TOY", caution: true)), "caution=trueは出す")
        if failures > 0 { exit(1) }
    }
}
