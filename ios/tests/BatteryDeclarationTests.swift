import Foundation

// 電池の申告(BatteryDeclaration)の自動選択・出品可否の判定・要約・送信JSONと、旧データの読み込みの単体テスト。
// 実行(iosディレクトリで): swiftc -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Models/BatteryDeclaration.swift BarcodeSedori/Sources/Models/ListingModels.swift BarcodeSedori/Sources/Models/OffersModels.swift BarcodeSedori/Sources/Models/SearchModels.swift BarcodeSedori/Sources/Models/PurchaseListItem.swift BarcodeSedori/Sources/Models/PriceSnapshot.swift tests/BatteryDeclarationTests.swift -o /tmp/bd && /tmp/bd

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

func battery(
    included: Bool? = nil,
    composition: String? = nil,
    kind: String? = nil,
    weight: Double? = nil,
    energy: Double? = nil,
    missing: [String] = [],
    isBatteryProduct: Bool = false
) -> BatteryInfo {
    BatteryInfo(
        included: included, composition: composition, kind: kind, weightGrams: weight,
        energyWh: energy, packaging: nil, missing: missing, isBatteryProduct: isBatteryProduct
    )
}

func info(required: Bool? = nil, hazmat: String? = nil, _ b: BatteryInfo? = nil) -> DangerousGoodsInfo {
    DangerousGoodsInfo(batteriesRequired: required, hazmat: hazmat, productType: nil, caution: false, battery: b)
}

func reason(
    hazmat: String = "none",
    _ choice: BatteryChoice?,
    _ composition: String? = nil,
    _ catalog: DangerousGoodsInfo? = nil,
    checked: Bool = true
) -> String? {
    BatteryDeclaration.blockReason(hazmat: hazmat, choice: choice, composition: composition, info: catalog, catalogChecked: checked)
}

func json(_ declaration: DangerousGoodsDeclaration) -> [String: Any] {
    let data = try! JSONEncoder().encode(declaration)
    return try! JSONSerialization.jsonObject(with: data) as! [String: Any]
}

@main
struct BatteryDeclarationTests {
    static func main() {
        typealias B = BatteryDeclaration

        // 自動選択
        check(B.catalogChoice(from: info(required: false, battery(included: true))) == .included, "付属ありなら電池不要でも付属")
        check(B.catalogChoice(from: info(required: true, battery(included: false))) == .separate, "必要で付属なしは別売り")
        check(B.catalogChoice(from: info(required: true, battery())) == nil, "必要で付属不明は未確認")
        check(B.catalogChoice(from: info(required: true)) == nil, "古い応答で電池ありは未確認")
        check(B.catalogChoice(from: info(required: false, battery(included: false))) == .noBattery, "不要はなし")
        check(B.catalogChoice(from: info()) == .noBattery, "情報なしはなし")

        // 材質
        check(B.displayName(of: "alkaline") == "アルカリ" && B.displayName(of: "NiMh") == "ニッケル水素", "材質の表示名")
        check(B.displayName(of: "zinc_carbon") == "マンガン(亜鉛炭素)" && B.displayName(of: "lithium") == "リチウム", "材質の表示名2")
        check(B.displayName(of: "lead_acid") == "lead_acid", "知らない材質はそのまま")
        let base = ["alkaline", "manganese", "NiMh", "lithium_ion", "lithium_polymer", "lithium_metal"]
        check(B.compositionOptions(catalog: nil, saved: nil) == base, "選べる材質")
        check(B.compositionOptions(catalog: "alkaline", saved: "lithium_ion") == base, "既にある材質は足さない")
        check(B.compositionOptions(catalog: "NiCAD", saved: "NiCAD") == ["NiCAD"] + base, "無い材質は先頭に一度だけ")
        check(B.compositionOptions(catalog: "NiCAD", saved: "silver_oxide").prefix(2).sorted() == ["NiCAD", "silver_oxide"], "カタログと保存値の両方")

        // 材質の分類はサーバー(batteryDeclaration.js)と揃える
        for c in ["lithium_manganese_dioxide", "lithium_thionyl_chloride", "lithium_air", "lithium_cobalt", "lithium_nickel_cobalt_aluminum", "lithium_nickel_manganese_cobalt", "lithium_phosphate", "lithium_titanate"] {
            check(B.isLithium(c), "リチウム扱い: \(c)")
        }
        for c in ["zinc", "zinc_chloride", "nickel_oxyhydroxide", "nickel_zinc"] {
            check(!B.isLithium(c) && reason(.included, c, nil, checked: false) == nil, "乾電池扱い: \(c)")
        }

        // 判定
        let hazmatMsg = "危険物に該当する商品はアプリからFBA出品できません。セラーセントラルから出品してください。"
        let productMsg = "電池そのものの商品はアプリからFBA出品できません。セラーセントラルから出品してください。"
        let notRegistered = "Amazonに電池の情報が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。"
        let mismatch = "電池の材質がAmazonの登録と違います。実物を確認してください。"
        let unsupported = "この種類の電池はアプリからFBA出品できません。セラーセントラルから出品してください。"
        check(reason(hazmat: "applicable", .noBattery) == hazmatMsg, "危険物は出品不可")
        check(reason(.noBattery, nil, info(battery(isBatteryProduct: true))) == productMsg, "電池そのものは出品不可")
        check(reason(nil) == "電池が付属するか、別売りかを選んでください。", "未確認")
        check(reason(.included) == "電池の材質を選んでください。", "材質なし")
        check(reason(.noBattery) == nil, "なしは出品可")
        check(reason(.separate) == nil, "別売りは出品可")
        check(reason(.included, "alkaline") == nil, "乾電池はカタログ情報なしでも可")
        let ion = info(required: true, battery(included: true, composition: "lithium_ion", kind: "lithium"))
        check(reason(.included, "lithium_ion", ion) == nil, "必要な値がそろうリチウムは可")
        let lacking = info(battery(included: true, composition: "lithium_ion", kind: "lithium", missing: ["A", "B"]))
        check(reason(.included, "lithium_ion", lacking) == "Amazonに「A」「B」が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。", "リチウム不足は項目名を示す")
        check(reason(.included, "lithium_metal", ion) == mismatch, "リチウム同士の食い違い")
        check(reason(.included, "alkaline", ion) == mismatch, "カタログがリチウムで乾電池を選んだ")
        check(reason(.included, "lithium_ion", info(battery(composition: "alkaline", kind: "dry"))) == mismatch, "カタログが乾電池でリチウムを選んだ")
        check(reason(.included, "lithium_ion", info(battery())) == notRegistered, "カタログに材質なしでリチウム")
        check(reason(.included, "lithium_ion", info(required: true)) == notRegistered, "古い応答でリチウム")
        check(reason(.included, "lithium_ion", nil) == "Amazonから電池の情報を取得できませんでした。時間をおいてもう一度お試しください。", "取得失敗でリチウム")
        check(B.catalogUsesBatteryNote == "Amazonの登録では電池を使う商品です。「なし」のままではアプリからFBA出品できません。", "なしのままの注意")
        let lithiumSeparate = "Amazonの登録ではリチウム電池が付属する商品です。「別売り」のままではアプリからFBA出品できません。"
        check(reason(.separate, nil, ion) == lithiumSeparate, "リチウム付属の登録で別売りは不可")
        check(reason(.separate, nil, info(battery(included: true, composition: "lithium_metal"))) == lithiumSeparate, "kindが無くても材質で判定")
        check(reason(.separate, nil, info(battery(included: true, composition: "alkaline", kind: "dry"))) == nil, "乾電池付属の登録で別売りは可")
        check(reason(.separate, nil, info(battery(included: false, composition: "lithium_ion", kind: "lithium"))) == nil, "付属でなければ別売りは可")
        check(reason(.included, "lithium_ion", nil, checked: false) == nil, "確認前はカタログの理由を出さない")
        check(reason(.included, "lead_acid") == unsupported, "対応外の材質")
        check(reason(.included, "lead_acid", info(battery(composition: "lead_acid", kind: "unsupported"))) == unsupported, "kindがunsupported")

        // 要約
        check(B.summary(hazmat: "none", choice: .noBattery, composition: nil) == "電池なし", "要約なし")
        check(B.summary(hazmat: "none", choice: .separate, composition: "alkaline") == "電池は別売り", "要約別売り")
        check(B.summary(hazmat: "none", choice: .included, composition: "alkaline") == "アルカリ・付属", "要約付属")
        check(B.summary(hazmat: "none", choice: .included, composition: "lithium_ion") == "リチウムイオン・付属", "要約リチウム")
        check(B.summary(hazmat: "applicable", choice: .noBattery, composition: nil) == "危険物に該当", "要約危険物")
        check(B.summary(hazmat: "none", choice: nil, composition: nil) == "確認してください", "要約未確認")
        check(B.summary(hazmat: "none", choice: .included, composition: nil) == "確認してください", "要約材質なし")

        check(B.detailText(weightGrams: 12.67, energyWh: 2.98) == "12.67g・2.98Wh", "詳細")
        check(B.detailText(weightGrams: nil, energyWh: 3) == "3Wh", "無い値は省く")
        check(B.detailText(weightGrams: nil, energyWh: nil) == nil, "両方無ければ出さない")

        // 送信JSON
        let none = json(B.declaration(hazmat: "none", choice: .noBattery, composition: "alkaline"))
        check(none["batteries"] as? String == "none" && none["batteriesIncluded"] as? Bool == false && none["cellComposition"] == nil, "なしのJSON")
        let separate = json(B.declaration(hazmat: "none", choice: .separate, composition: "alkaline"))
        check(separate["batteries"] as? String == "required" && separate["batteriesIncluded"] as? Bool == false && separate["cellComposition"] == nil, "別売りのJSON")
        let included = json(B.declaration(hazmat: "none", choice: .included, composition: "alkaline"))
        check(included["batteries"] as? String == "required" && included["batteriesIncluded"] as? Bool == true && included["cellComposition"] as? String == "alkaline" && included["hazmat"] as? String == "none", "付属のJSON")
        check(json(B.declaration(hazmat: "none", choice: .included, composition: nil))["cellComposition"] == nil, "材質nilは省略")
        check(json(.none)["batteriesIncluded"] as? Bool == false, "既定値もbatteriesIncludedを持つ")
        check(B.declaration(hazmat: "none", choice: nil, composition: "alkaline").batteryChoice == nil, "未確認の往復")
        check(B.declaration(hazmat: "none", choice: .included, composition: "NiMh").batteryChoice == .included, "付属の往復")

        // 一括出品
        let confirm = "仕入れ内容を開いて電池の情報を確認してください。"
        func bulk(_ h: String, _ c: BatteryChoice?, _ m: String?) -> String? {
            B.bulkBlockReason(B.declaration(hazmat: h, choice: c, composition: m))
        }
        check(bulk("applicable", .noBattery, nil) == hazmatMsg, "一括: 危険物")
        check(bulk("none", nil, nil) == confirm, "一括: 未確認")
        check(bulk("none", .included, nil) == confirm, "一括: 材質なし")
        check(bulk("none", .noBattery, nil) == nil && bulk("none", .separate, nil) == nil, "一括: なし・別売りは送る")
        check(bulk("none", .included, "lithium_ion") == nil, "一括: リチウムは送る")

        // 旧データ・古い応答
        func decode<T: Decodable>(_ type: T.Type, _ text: String) -> T? {
            let decoder = JSONDecoder()
            decoder.dateDecodingStrategy = .iso8601
            return try? decoder.decode(type, from: Data(text.utf8))
        }
        let old = decode(DangerousGoodsInfo.self, #"{"batteriesRequired":true,"hazmat":null,"productType":null,"caution":false}"#)
        check(old != nil && old?.battery == nil, "batteryの無い古い応答")
        let new = decode(DangerousGoodsInfo.self, #"{"batteriesRequired":true,"hazmat":null,"productType":null,"caution":false,"battery":{"included":true,"composition":"lithium_ion","kind":"lithium","weightGrams":12.67,"energyWh":2.98,"packaging":null,"missing":[],"isBatteryProduct":false}}"#)
        check(new?.battery?.weightGrams == 12.67 && new?.battery?.included == true, "batteryのある応答")
        let oldItem = decode(PurchaseListItem.self, #"{"id":"00000000-0000-0000-0000-000000000001","addedAt":"2026-01-01T00:00:00Z","asin":"A1","isListed":false,"dgBatteries":"required"}"#)
        check(oldItem != nil && oldItem?.dgBatteriesIncluded == nil && oldItem?.dgCellComposition == nil, "旧データが読める")
        check(oldItem != nil && oldItem?.dangerousGoods.batteryChoice == nil, "旧データの電池ありは未確認")
        var saved = PurchaseListItem(asin: "A1", title: nil, imageUrl: nil, scannedCode: nil, isbn13: nil, salesRank: nil, dgBatteries: "required", dgBatteriesIncluded: true, dgCellComposition: "alkaline")
        let round = try? JSONDecoder().decode(PurchaseListItem.self, from: JSONEncoder().encode(saved))
        check(round?.dangerousGoods.batteriesIncluded == true && round?.dangerousGoods.cellComposition == "alkaline", "保存の往復")
        saved.dgBatteries = nil
        check(saved.dangerousGoods == .none, "電池なしは付属の値を持たない")

        // カタログの反映
        func apply(
            _ catalog: DangerousGoodsInfo?, _ s: BatterySelection, new: Bool = true,
            hazmatTouched: Bool = false, batteryTouched: Bool = false
        ) -> BatterySelection {
            B.applyingCatalog(catalog, to: s, isNewItem: new, hazmatTouched: hazmatTouched, batteryTouched: batteryTouched)
        }
        let blank = BatterySelection(hazmat: "none", choice: .noBattery, composition: nil)
        let auto = apply(info(required: true, hazmat: "applicable", battery(included: true, composition: "alkaline", kind: "dry")), blank)
        check(auto.hazmat == "applicable" && auto.choice == .included && auto.composition == "alkaline" && auto.filledFromCatalog, "新規は自動選択")
        check(apply(info(required: true, battery()), blank).choice == nil, "新規で付属不明は未確認")
        check(apply(nil, blank) == blank, "取得失敗は変えない")
        let touched = apply(ion, blank, batteryTouched: true)
        check(touched.choice == .noBattery && !touched.filledFromCatalog, "触った電池は上書きしない")
        check(apply(info(hazmat: "applicable"), blank, hazmatTouched: true).hazmat == "none", "触った危険物は上書きしない")
        let early = BatterySelection(hazmat: "none", choice: .included, composition: nil)
        check(apply(ion, early, batteryTouched: true).composition == "lithium_ion", "先に付属を選んでいたら材質だけ入れる")
        check(apply(ion, early, new: false).composition == nil, "編集の保存値は変えない")
        check(apply(ion, blank, new: false) == blank, "編集の「なし」は変えない")
        let legacy = BatterySelection(hazmat: "none", choice: nil, composition: nil)
        let filled = apply(ion, legacy, new: false)
        check(filled.choice == .included && filled.composition == "lithium_ion" && filled.filledFromCatalog, "未確認の旧データはカタログ値")
        check(apply(info(), legacy, new: false).choice == nil, "カタログに情報が無ければ未確認のまま")
        check(apply(ion, legacy, new: false, batteryTouched: true).choice == nil, "触った未確認は上書きしない")

        if failures > 0 { exit(1) }
    }
}
