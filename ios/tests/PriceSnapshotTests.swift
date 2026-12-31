import Foundation

// 仕入れ内容を開いたときの価格の取り直し(PriceSnapshot)の単体テスト。
// 実行: swiftc -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache ios/BarcodeSedori/Sources/Models/PriceSnapshot.swift ios/BarcodeSedori/Sources/Models/SearchModels.swift ios/BarcodeSedori/Sources/Models/OffersModels.swift ios/BarcodeSedori/Sources/Models/ListingModels.swift ios/tests/PriceSnapshotTests.swift -o /tmp/ps && /tmp/ps

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

func offer(_ landed: Int) -> Offer {
    Offer(condition: nil, price: landed, shipping: 0, landed: landed, isBuyBox: nil, isAmazon: nil, sameCount: nil)
}

/// サーバーの応答を模す。失敗した区分は「オファー空・出品者数nil」で返る。
func result(
    asin: String? = "A1",
    newLandeds: [Int] = [1500],
    usedLandeds: [Int] = [900],
    newSellers: Int? = 3,
    usedSellers: Int? = 4,
    referencePrice: Int? = 1500,
    releaseDate: String? = nil,
    hasOffers: Bool = true
) -> SearchResult {
    let offers = OffersResult(
        source: "spapi", referencePrice: referencePrice,
        newCount: newLandeds.count, usedCount: usedLandeds.count, releaseDate: releaseDate,
        new: newLandeds.map(offer), used: usedLandeds.map(offer)
    )
    return SearchResult(
        codeType: .jan, asin: asin, title: nil, isbn13: nil, imageUrl: nil, salesRank: nil,
        releaseDate: nil, modelNumber: nil,
        prices: SearchPrices(cart: nil, new: newLandeds.min(), used: usedLandeds.min(), points: nil),
        source: "spapi",
        offers: hasOffers ? offers : nil,
        profitInputs: ProfitInputs(
            listPrice: nil,
            sellerCounts: ProfitInputs.ConditionCounts(new: newSellers, used: usedSellers),
            breakEven: nil
        ),
        quota: nil, keepaDebug: nil
    )
}

@main
struct PriceSnapshotTests {
    static func main() {
        let old = PriceSnapshot(
            offers: OffersResult(source: "spapi", referencePrice: 2000, newCount: 1, usedCount: 1,
                                 releaseDate: "2020-01-01", new: [offer(2000)], used: [offer(1200)]),
            landedPrices: LandedPrices(new: 2100, used: 1300),
            plainPrices: LandedPrices(new: 2000, used: 1200),
            sellerCounts: ProfitInputs.ConditionCounts(new: 1, used: 1)
        )

        // 両方成功
        if let m = old.merging(result(), expectedAsin: "A1") {
            let s = m.snapshot
            check(m.newSucceeded && m.usedSucceeded, "両方成功は両方のフラグがtrue")
            check(s.offers?.new?.first?.landed == 1500 && s.offers?.used?.first?.landed == 900, "両方成功: オファーを差し替え")
            check(s.offers?.newCount == 1 && s.offers?.referencePrice == 1500, "両方成功: 件数と参考価格")
            check(s.offers?.releaseDate == "2020-01-01", "発売日が無ければ前の値")
            check(s.plainPrices == LandedPrices(new: 1500, used: 900), "両方成功: 簡易価格")
            check(s.landedPrices == nil, "両方成功: Keepa価格を消す")
            check(s.sellerCounts == ProfitInputs.ConditionCounts(new: 3, used: 4), "両方成功: 出品者数")
        } else { check(false, "両方成功") }
        check(old.merging(result(releaseDate: "2021-02-02"), expectedAsin: "A1")?.snapshot.offers?.releaseDate == "2021-02-02", "新しい発売日を使う")

        // 新品だけ失敗
        if let m = old.merging(result(newLandeds: [], newSellers: nil, referencePrice: nil), expectedAsin: "A1") {
            let s = m.snapshot
            check(!m.newSucceeded && m.usedSucceeded, "新品失敗はnewだけfalse")
            check(s.offers?.new?.first?.landed == 2000 && s.offers?.newCount == 1 && s.offers?.referencePrice == 2000, "新品失敗: 新品のオファーと参考価格は前の値")
            check(s.plainPrices == LandedPrices(new: 2000, used: 900), "新品失敗: 簡易価格")
            check(s.landedPrices == LandedPrices(new: 2100, used: nil), "新品失敗: Keepa価格は新品だけ残す")
            check(s.sellerCounts == ProfitInputs.ConditionCounts(new: 1, used: 4), "新品失敗: 出品者数")
            check(s.offers?.used?.first?.landed == 900, "新品失敗: 中古は差し替え")
        } else { check(false, "新品だけ失敗") }

        // 中古だけ失敗
        if let m = old.merging(result(usedLandeds: [], usedSellers: nil), expectedAsin: "A1") {
            let s = m.snapshot
            check(m.newSucceeded && !m.usedSucceeded, "中古失敗はusedだけfalse")
            check(s.offers?.used?.first?.landed == 1200 && s.offers?.usedCount == 1, "中古失敗: 中古のオファーは前の値")
            check(s.offers?.new?.first?.landed == 1500, "中古失敗: 新品は差し替え")
            check(s.plainPrices == LandedPrices(new: 1500, used: 1200), "中古失敗: 簡易価格")
            check(s.landedPrices == LandedPrices(new: nil, used: 1300), "中古失敗: Keepa価格は中古だけ残す")
            check(s.sellerCounts == ProfitInputs.ConditionCounts(new: 3, used: 1), "中古失敗: 出品者数")
        } else { check(false, "中古だけ失敗") }

        // 使えない結果
        check(old.merging(result(newLandeds: [], usedLandeds: [], newSellers: nil, usedSellers: nil), expectedAsin: "A1") == nil, "両方失敗はnil")
        check(old.merging(result(asin: "B2"), expectedAsin: "A1") == nil, "ASIN不一致はnil")
        check(old.merging(result(asin: nil), expectedAsin: "A1") == nil, "ASIN無しはnil")
        check(old.merging(result(hasOffers: false), expectedAsin: "A1") == nil, "offers無しはnil")

        // 出品0件は成功扱い
        if let m = old.merging(result(newLandeds: [], usedLandeds: [], newSellers: 0, usedSellers: 0, referencePrice: nil), expectedAsin: "A1") {
            let s = m.snapshot
            check(m.newSucceeded && m.usedSucceeded, "出品0件は成功")
            check(s.offers?.new?.isEmpty == true && s.offers?.used?.isEmpty == true && s.offers?.referencePrice == nil, "出品0件: 古いオファーが消える")
            check(s.plainPrices == nil && s.landedPrices == nil, "出品0件: 古い価格とKeepa価格が消える")
            check(ListingModels.autoFillListingPrice(offers: s.offers, condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: s.landedPrices, plainPrices: s.plainPrices) == nil, "出品0件: 自動入力額は無し")
        } else { check(false, "出品0件") }

        // 前の値が全部nilの古いデータ
        let empty = PriceSnapshot()
        check(empty.merging(result(), expectedAsin: "A1")?.snapshot.offers?.new?.first?.landed == 1500, "古いデータ: 両方成功")
        if let s = empty.merging(result(usedLandeds: [], usedSellers: nil), expectedAsin: "A1")?.snapshot {
            check(s.offers?.used == nil && s.offers?.usedCount == nil, "古いデータ: 失敗側はnilのまま")
            check(s.sellerCounts == ProfitInputs.ConditionCounts(new: 3, used: nil), "古いデータ: 失敗側の出品者数はnil")
            check(s.landedPrices == nil, "古いデータ: Keepa価格はnilのまま")
        } else { check(false, "古いデータ: 片方失敗") }

        // 価格を入れ直してよいか
        check(PriceSnapshot.shouldReplacePrice(isNewItem: true, current: 900, lastAutoFilled: 900, isEditing: false), "自動のままは入れ直す")
        check(PriceSnapshot.shouldReplacePrice(isNewItem: true, current: nil, lastAutoFilled: nil, isEditing: false), "自動入力が空のままなら入れる")
        check(!PriceSnapshot.shouldReplacePrice(isNewItem: true, current: 1000, lastAutoFilled: 900, isEditing: false), "手入力は変えない")
        check(!PriceSnapshot.shouldReplacePrice(isNewItem: true, current: nil, lastAutoFilled: 900, isEditing: false), "手で消した価格は変えない")
        check(!PriceSnapshot.shouldReplacePrice(isNewItem: true, current: 900, lastAutoFilled: 900, isEditing: true), "入力中は変えない")
        check(!PriceSnapshot.shouldReplacePrice(isNewItem: false, current: 900, lastAutoFilled: 900, isEditing: false), "保存済みは変えない")

        if failures > 0 { print("\(failures) failures"); exit(1) }
        print("ALL PASSED")
    }
}
