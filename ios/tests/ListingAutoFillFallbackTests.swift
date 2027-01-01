import Foundation

// Keepa経路の出品価格自動入力フォールバックと手数料概算(ListingModels)の単体テスト。
// 実行: swiftc -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Models/ListingModels.swift BarcodeSedori/Sources/Models/OffersModels.swift tests/ListingAutoFillFallbackTests.swift -o /tmp/lf && /tmp/lf

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

@main
struct ListingAutoFillFallbackTests {
    static func main() {
        let landed = LandedPrices(new: 1600, used: 700)
        let plain = LandedPrices(new: 1500, used: 600)

        // オファー無し: 送料込み優先
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .newNew, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: landed, plainPrices: plain) == 1600, "新品はlanded.new")
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: landed, plainPrices: plain) == 700, "中古はlanded.used")
        // landedが無ければprices.new/used
        let noUsedLanded = LandedPrices(new: nil, used: nil)
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: noUsedLanded, plainPrices: plain) == 600, "landed無しはplain.used")
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .newNew, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: nil, plainPrices: plain) == 1500, "landed nilはplain.new")
        // 何も無ければnil
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .newNew, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false) == nil, "全部無しはnil")
        // 配送料差し引きは従来どおり、1円下限
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .usedGood, shippingIncome: 300, subtractShipping: true, ignoresConditionGrade: false, landedPrices: landed, plainPrices: plain) == 400, "配送料を引く")
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .usedGood, shippingIncome: 900, subtractShipping: true, ignoresConditionGrade: false, landedPrices: landed, plainPrices: plain) == 1, "下限1円")

        // 中古の出品・価格が無いときは新品の最安値へフォールバックする
        func offer(_ landed: Int) -> Offer {
            Offer(condition: nil, price: landed, shipping: 0, landed: landed, isBuyBox: nil, isAmazon: nil, sameCount: nil)
        }
        func offers(new: [Offer]?, used: [Offer]?) -> OffersResult {
            OffersResult(source: nil, referencePrice: nil, newCount: nil, usedCount: nil, releaseDate: nil, new: new, used: used)
        }
        let newOnly = offers(new: [offer(2000), offer(1800)], used: [])
        check(ListingModels.autoFillListingPrice(offers: newOnly, condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false) == 1800, "中古無し+新品オファー→新品最安(オファー優先)")
        let onlyNewKeepa = LandedPrices(new: 1600, used: nil)
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: onlyNewKeepa, plainPrices: nil) == 1600, "中古無し+Keepa landed.newのみ→1600")
        check(ListingModels.autoFillListingPrice(offers: offers(new: [offer(1800)], used: nil), condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: nil, plainPrices: LandedPrices(new: 1500, used: nil)) == 1800, "中古無し→新品オファーがKeepaより優先")
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: nil, plainPrices: LandedPrices(new: 1500, used: nil)) == 1500, "中古無し→plain.newまで落ちる")
        let withUsed = offers(new: [offer(1800)], used: [offer(900), offer(1000)])
        check(ListingModels.autoFillListingPrice(offers: withUsed, condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: landed, plainPrices: plain) == 900, "中古オファーがあれば中古(従来どおり)")
        check(ListingModels.autoFillListingPrice(offers: offers(new: nil, used: [offer(900)]), condition: .newNew, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false) == nil, "新品条件は中古へ落とさない(nil)")
        check(ListingModels.autoFillListingPrice(offers: nil, condition: .usedGood, shippingIncome: 0, subtractShipping: false, ignoresConditionGrade: false, landedPrices: LandedPrices(new: nil, used: nil), plainPrices: LandedPrices(new: nil, used: nil)) == nil, "中古も新品も無ければnil")
        check(ListingModels.autoFillListingPrice(offers: newOnly, condition: .usedGood, shippingIncome: 300, subtractShipping: true, ignoresConditionGrade: false) == 1500, "フォールバックにも配送料を引く")

        // 同じコンディションの最安値を優先(既定)/ 設定オンは新品・中古の区分だけで選ぶ
        func graded(_ condition: String, _ landed: Int?) -> Offer {
            Offer(condition: condition, price: landed, shipping: 0, landed: landed, isBuyBox: nil, isAmazon: nil, sameCount: nil)
        }
        func fill(_ result: OffersResult?, _ condition: ListingConditionType, ignores: Bool, shipping: Int = 0, landed: LandedPrices? = nil) -> Int? {
            ListingModels.autoFillListingPrice(offers: result, condition: condition, shippingIncome: shipping, subtractShipping: shipping > 0, ignoresConditionGrade: ignores, landedPrices: landed)
        }
        let grades = offers(new: [graded("new", 2000)], used: [graded("acceptable", 500), graded("good", 900)])
        check(fill(grades, .usedGood, ignores: false) == 900, "可500・良い900で良い→900")
        check(fill(grades, .usedAcceptable, ignores: false) == 500, "可500・良い900で可→500")
        check(fill(grades, .usedGood, ignores: true) == 500, "設定オンで良い→中古全体の500")
        check(fill(grades, .usedVeryGood, ignores: false) == 500, "同じコンディションが無ければ中古全体の最安")
        check(fill(grades, .usedVeryGood, ignores: false, landed: LandedPrices(new: nil, used: 100)) == 500, "中古全体のオファーはKeepaより優先")
        let manyGood = offers(new: nil, used: [graded("acceptable", 500), graded("good", 1200), graded("good", 900), graded("good", 1000)])
        check(fill(manyGood, .usedGood, ignores: false) == 900, "同じコンディションが複数なら最安")
        let goodWithoutLanded = offers(new: nil, used: [graded("acceptable", 500), graded("good", nil)])
        check(fill(goodWithoutLanded, .usedGood, ignores: false) == 500, "同じコンディションのlandedがnilなら中古全体へ")
        let allGrades = offers(new: [graded("new", 2000)], used: [graded("like_new", 1400), graded("very_good", 1300), graded("good", 1200), graded("acceptable", 1100), graded("other", 100)])
        let expected: [(ListingConditionType, Int)] = [(.newNew, 2000), (.usedLikeNew, 1400), (.usedVeryGood, 1300), (.usedGood, 1200), (.usedAcceptable, 1100)]
        for (condition, price) in expected {
            check(fill(allGrades, condition, ignores: false) == price, "コンディションコードの対応: \(condition.displayName)→\(price)")
        }
        check(fill(grades, .usedGood, ignores: false, shipping: 300) == 600, "同じコンディションの価格にも配送料を引く")
        for ignores in [false, true] {
            check(fill(grades, .newNew, ignores: ignores) == 2000, "新品は両設定で同じ(ignores=\(ignores))")
            check(fill(offers(new: [graded("new", 2000), graded("new", 1800)], used: []), .usedGood, ignores: ignores) == 1800, "中古が無ければ新品(ignores=\(ignores))")
            check(fill(nil, .usedGood, ignores: ignores, landed: landed) == 700, "Keepaのみなら両設定で同じ(ignores=\(ignores))")
        }

        // 手数料: feeInfo nil → 15% + 80円 + 税
        let d = ListingModels.estimateFees(price: 1000, shipping: 0, feeInfo: nil)
        check(d.referral == 154 && d.closing == 140 && d.tax == 29 && d.total == 323, "feeInfo nilは15.4%+140円(税29)")
        // 非メディア10%: 成約料なし
        let n = ListingModels.estimateFees(price: 2000, shipping: 0, feeInfo: FeeInfo(referralFeePercent: 10, hasClosingFee: false))
        check(n.referral == 200 && n.closing == 0 && n.tax == 20 && n.total == 220, "非メディア10%は成約料0")
        // メディア/不明は80円
        let m = ListingModels.estimateFees(price: 2000, shipping: 0, feeInfo: FeeInfo(referralFeePercent: 15, hasClosingFee: true))
        check(m.closing == 140 && m.total == 300 + 140 + 44, "メディアは140円")
        let u = ListingModels.estimateFees(price: 2000, shipping: 100, feeInfo: FeeInfo(referralFeePercent: 8, hasClosingFee: nil))
        check(u.referral == 168 && u.closing == 140, "不明は140円・配送料が基礎に含まれる")
        // 料率nilは15%
        let r = ListingModels.estimateFees(price: 1000, shipping: 0, feeInfo: FeeInfo(referralFeePercent: nil, hasClosingFee: false))
        check(r.referral == 154 && r.closing == 0, "料率nilは15.4%")

        if failures > 0 { print("\(failures) failures"); exit(1) }
        print("ALL PASSED")
    }
}
