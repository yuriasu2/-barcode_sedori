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
        let mismatch = "電池の材質がAmazonの商品情報と違います。実物を確認してください。"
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
        check(B.catalogUsesBatteryNote == "Amazonの商品情報では電池を使う商品です。「なし」のままではアプリからFBA出品できません。", "なしのままの注意")
        let lithiumSeparate = "Amazonの商品情報ではリチウム電池が付属する商品です。「別売り」のままではアプリからFBA出品できません。"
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

        // 一括出品: 未回答の商品をカタログだけで出品してよいか
        let unanswered = "仕入れ内容を開いて、危険物・電池を確認してください。"
        func auto(_ i: DangerousGoodsInfo?) -> String? { B.unansweredBulkBlockReason(i) }
        func cautionInfo(required: Bool? = nil, hazmat: String? = nil) -> DangerousGoodsInfo {
            DangerousGoodsInfo(batteriesRequired: required, hazmat: hazmat, productType: "TOY", caution: true, battery: battery())
        }
        var unknownHazmat = info(required: false, hazmat: "applicable", battery())
        unknownHazmat.hazmatUnknown = true
        check(auto(info(battery())) == nil, "未回答: 登録なし・電池を使いがちでない商品は送る")
        check(auto(info(required: false, hazmat: "not_applicable", battery())) == nil, "未回答: 電池なし・危険物でないは送る")
        check(auto(info(required: false, hazmat: "not_applicable")) == nil, "未回答: batteryの無い古い応答も判定できる")
        check(auto(info(required: true, battery())) == unanswered, "未回答: 電池ありは止める")
        check(auto(info(battery(included: true))) == unanswered, "未回答: 電池付属は止める")
        check(auto(info(battery(composition: "alkaline", kind: "dry"))) == unanswered, "未回答: 材質だけの登録も止める")
        check(auto(info(battery(isBatteryProduct: true))) == unanswered, "未回答: 電池そのものは止める")
        check(auto(info(required: false, hazmat: "applicable", battery())) == unanswered, "未回答: 危険物は止める")
        check(auto(unknownHazmat) == unanswered, "未回答: 危険物が不明なら止める")
        check(auto(cautionInfo()) == unanswered, "未回答: 電池を使いがちで登録なしは止める")
        check(auto(nil) == "Amazonの商品情報を取得できませんでした。時間をおいてもう一度出品するか、" + unanswered, "未回答: 取得失敗は止める")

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
        check(oldItem != nil && oldItem?.fbaFee == nil, "fbaFeeキーの無い旧データが読める")
        var saved = PurchaseListItem(asin: "A1", title: nil, imageUrl: nil, scannedCode: nil, isbn13: nil, salesRank: nil, dgBatteries: "required", dgBatteriesIncluded: true, dgCellComposition: "alkaline")
        let round = try? JSONDecoder().decode(PurchaseListItem.self, from: JSONEncoder().encode(saved))
        check(round?.dangerousGoods.batteriesIncluded == true && round?.dangerousGoods.cellComposition == "alkaline", "保存の往復")
        saved.dgBatteries = nil
        check(saved.dangerousGoods == .none, "電池なしは付属の値を持たない")

        // 足りない項目の入力
        let count = "電池の種類と数", cells = "リチウムイオン電池の数", energy = "電力量"
        func catalog(_ composition: String, _ missing: [String], product: Bool = false) -> DangerousGoodsInfo {
            info(battery(included: true, composition: composition, kind: "lithium", missing: missing, isBatteryProduct: product))
        }
        func fields(_ composition: String, _ missing: [String], hazmat: String = "none", choice: BatteryChoice? = .included, selected: String? = nil, product: Bool = false) -> [BatteryInputField] {
            B.inputFields(hazmat: hazmat, choice: choice, composition: selected ?? composition, info: catalog(composition, missing, product: product))
        }
        for c in ["lithium_ion", "lithium_polymer", "lithium_cobalt", "lithium_nickel_cobalt_aluminum", "lithium_nickel_manganese_cobalt", "lithium_phosphate", "lithium_titanate"] {
            check(fields(c, [energy, count, cells]) == [.batteryCount, .ionCells, .energy], "欄を出す: \(c)")
        }
        check(fields("lithium_ion", [cells]) == [.ionCells], "足りない欄だけ出す")
        check(BatteryInputField.allCases.map(\.label) == ["電池の数", "セルの数", "容量・電力量"], "欄の名前")
        for other in ["電池の重量", "電池の包装方法", "リチウム金属電池の数", "リチウムの重量"] {
            check(fields("lithium_ion", [count, other]).isEmpty, "混在では出さない: \(other)")
        }
        for c in ["lithium", "lithium_metal", "lithium_manganese_dioxide", "lithium_thionyl_chloride", "lithium_air", "alkaline"] {
            check(fields(c, [count]).isEmpty, "イオン系以外は出さない: \(c)")
        }
        check(fields("lithium_ion", []).isEmpty, "不足なしは出さない")
        check(fields("lithium_ion", [count], selected: "lithium_polymer").isEmpty, "材質がカタログと違えば出さない")
        check(fields("lithium_ion", [count], hazmat: "applicable").isEmpty, "危険物は出さない")
        check(fields("lithium_ion", [count], choice: .separate).isEmpty, "別売りは出さない")
        check(fields("lithium_ion", [count], product: true).isEmpty, "電池そのものは出さない")
        check(B.inputFields(hazmat: "none", choice: .included, composition: "lithium_ion", info: nil).isEmpty, "カタログなしは出さない")

        // 未入力と範囲外
        let all = catalog("lithium_ion", [count, cells, energy])
        func inputReason(_ input: BatteryInput, _ c: DangerousGoodsInfo = all) -> String? {
            B.blockReason(hazmat: "none", choice: .included, composition: "lithium_ion", info: c, catalogChecked: true, input: input)
        }
        check(inputReason(BatteryInput(), catalog("lithium_ion", [count])) == "「電池の数」を入力してください。", "未入力")
        check(inputReason(BatteryInput()) == "「電池の数」「セルの数」「容量・電力量」を入力してください。", "未入力は欄を並べる")
        check(inputReason(BatteryInput(batteryCount: 1, ionCells: 20, energyValue: 30000)) == nil, "そろえば出品可(上限)")
        check(inputReason(BatteryInput(batteryCount: 20, ionCells: 1, energyValue: 1)) == nil, "下限")
        check(inputReason(BatteryInput(batteryCount: 0, ionCells: 1, energyValue: 500)) == "「電池の数」は1〜20で入力してください。", "数の範囲外")
        check(inputReason(BatteryInput(batteryCount: 1, ionCells: 21, energyValue: 500)) == "「セルの数」は1〜20で入力してください。", "セルの範囲外")
        check(inputReason(BatteryInput(batteryCount: 1, ionCells: 1, energyValue: 30001)) == "「容量・電力量」は1〜30000mAhで入力してください。", "mAhの範囲外")
        check(inputReason(BatteryInput(batteryCount: 1, ionCells: 1, energyValue: 0.5)) == "「容量・電力量」は1〜30000mAhで入力してください。", "mAhの下限")
        check(inputReason(BatteryInput(batteryCount: 1, ionCells: 1, energyValue: 0.01, energyUnit: .wattHours)) == nil, "Whの下限")
        check(inputReason(BatteryInput(batteryCount: 1, ionCells: 1, energyValue: 100.1, energyUnit: .wattHours)) == "「容量・電力量」は0.01〜100Whで入力してください。", "Whの範囲外")
        check(inputReason(BatteryInput(batteryCount: 21)) == "「セルの数」「容量・電力量」を入力してください。「電池の数」は1〜20で入力してください。", "未入力と範囲外")
        check(inputReason(BatteryInput(ionCells: 99), catalog("lithium_ion", [count])) == "「電池の数」を入力してください。", "出ていない欄は見ない")
        check(B.summary(hazmat: "none", choice: .included, composition: "lithium_ion", needsBatteryInput: true) == "確認してください", "入力が足りない間の要約")

        // 文字列の読み取り
        check(B.parseCount(" 2 ") == 2 && B.parseCount("") == nil && B.parseCount("1.5") == nil, "整数の読み取り")
        check(B.parseNumber("3.7", decimalSeparator: ".") == 3.7 && B.parseNumber("3.", decimalSeparator: ".") == 3 && B.parseNumber("0.0", decimalSeparator: ".") == 0, "小数の読み取り")
        check(B.parseNumber("3,7", decimalSeparator: ",") == 3.7 && B.parseNumber("", decimalSeparator: ".") == nil && B.parseNumber("nan", decimalSeparator: ".") == nil && B.parseNumber("abc", decimalSeparator: ".") == nil, "小数の読み取り2")
        check(B.numberText(500, decimalSeparator: ".") == "500" && B.numberText(30000, decimalSeparator: ".") == "30000" && B.numberText(3.7, decimalSeparator: ",") == "3,7" && B.numberText(nil, decimalSeparator: ".") == "", "数値の表示")

        // 送る形
        func sent(_ composition: String, _ input: BatteryInput?, choice: BatteryChoice = .included) -> [String: Any]? {
            json(B.declaration(hazmat: "none", choice: choice, composition: composition, input: input))["batteryInput"] as? [String: Any]
        }
        check(sent("lithium_ion", nil)?.isEmpty == true && sent("lithium_polymer", BatteryInput())?.isEmpty == true, "空でも{}を付ける")
        let full = sent("lithium_ion", BatteryInput(batteryCount: 2, ionCells: 1, energyValue: 3.7, energyUnit: .wattHours))
        let sentEnergy = full?["energy"] as? [String: Any]
        check(full?["batteryCount"] as? Int == 2 && full?["ionCells"] as? Int == 1 && sentEnergy?["value"] as? Double == 3.7 && sentEnergy?["unit"] as? String == "watt_hours", "全部の項目")
        check((sent("lithium_ion", BatteryInput(energyValue: 500))?["energy"] as? [String: Any])?["unit"] as? String == "milliampere_hour", "mAhの単位名")
        let partial = sent("lithium_ion", BatteryInput(batteryCount: 3))
        check(partial?.count == 1 && partial?["batteryCount"] as? Int == 3, "無い項目は省く")
        check(sent("lithium_ion", BatteryInput(batteryCount: 0, ionCells: 21, energyValue: 101, energyUnit: .wattHours))?.isEmpty == true, "範囲外は含めない")
        for c in ["alkaline", "lithium_metal", "lithium"] {
            check(sent(c, BatteryInput(batteryCount: 1)) == nil, "イオン系以外は付けない: \(c)")
        }
        check(sent("lithium_ion", BatteryInput(batteryCount: 1), choice: .separate) == nil, "別売りは付けない")
        let item = PurchaseListItem(asin: "A1", title: nil, imageUrl: nil, scannedCode: nil, isbn13: nil, salesRank: nil, dgBatteries: "required", dgBatteriesIncluded: true, dgCellComposition: "lithium_ion", dgBatteryInput: BatteryInput(batteryCount: 30, ionCells: 2))
        let itemSent = json(B.withInput(item.dangerousGoods, item.dgBatteryInput))["batteryInput"] as? [String: Any]
        check(itemSent?.count == 1 && itemSent?["ionCells"] as? Int == 2, "一括出品の送信")
        let itemRound = try? JSONDecoder().decode(PurchaseListItem.self, from: JSONEncoder().encode(item))
        check(itemRound?.dgBatteryInput == BatteryInput(batteryCount: 30, ionCells: 2), "入力は範囲外も残る")

        // capacityMah
        let mah = decode(DangerousGoodsInfo.self, #"{"batteriesRequired":true,"hazmat":null,"productType":null,"caution":false,"battery":{"included":true,"composition":"lithium_ion","kind":"lithium","weightGrams":35,"energyWh":null,"capacityMah":350,"packaging":null,"missing":[],"isBatteryProduct":false}}"#)
        check(mah?.battery?.capacityMah == 350, "capacityMahのある応答")
        check(new != nil && new?.battery?.capacityMah == nil, "capacityMahの無い応答")
        check(oldItem != nil && oldItem?.dgBatteryInput == nil, "旧データに入力は無い")
        check(B.detailText(weightGrams: 35, energyWh: nil, capacityMah: 350) == "35g・350mAh", "詳細mAh")
        check(B.detailText(weightGrams: 35, energyWh: 1.3, capacityMah: 350) == "35g・1.3Wh", "Wh優先")

        // 日本語名
        let names = [
            "lithium_phosphate": "リン酸鉄リチウム", "lithium_cobalt": "コバルト酸リチウム",
            "lithium_nickel_cobalt_aluminum": "リチウムイオン(NCA)", "lithium_nickel_manganese_cobalt": "リチウムイオン(NMC)",
            "lithium_titanate": "チタン酸リチウム", "lithium_manganese_dioxide": "二酸化マンガンリチウム",
            "lithium_thionyl_chloride": "塩化チオニルリチウム", "lithium_air": "リチウム空気", "zinc": "亜鉛",
            "zinc_chloride": "塩化亜鉛", "nickel_oxyhydroxide": "オキシ水酸化ニッケル", "nickel_zinc": "ニッケル亜鉛",
        ]
        for (value, name) in names {
            check(B.displayName(of: value) == name, "日本語名: \(value)")
        }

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

        // 注記
        let dryInfo = info(required: true, battery(included: true, composition: "alkaline", kind: "dry"))
        let dryNote = "上記はAmazonの商品情報から入力しました。実物と違うときは直してください。"
        let lithiumSource = "上記はAmazonの商品情報です。実物と違うときは、セラーセントラルから出品してください。"
        func note(_ choice: BatteryChoice?, _ composition: String?, _ filled: Bool, _ i: DangerousGoodsInfo?) -> String? {
            var s = BatterySelection(hazmat: "none", choice: choice, composition: composition)
            s.filledFromCatalog = filled
            return B.note(selection: s, info: i)
        }
        check(note(.included, "alkaline", true, dryInfo) == dryNote, "乾電池の注記")
        check(note(.included, "alkaline", false, dryInfo) == nil, "乾電池の編集では出さない")
        check(note(.included, "manganese", true, dryInfo) == nil, "材質を変えたら出さない")
        check(note(.separate, nil, true, info(required: true, battery(included: false))) == dryNote, "別売りの注記")
        check(note(.included, nil, true, info(required: true, battery(included: true))) == nil, "材質が空なら出さない")
        check(note(.included, "lithium_ion", true, ion) == lithiumSource + B.lithiumNote, "リチウムは直すよう言わない")
        check(note(.included, "lithium_ion", false, ion) == lithiumSource + B.lithiumNote, "リチウムは編集でも出す")
        check(note(.included, "lithium_ion", false, nil) == B.lithiumNote, "取得前は危険物の注意だけ")
        check(note(.included, "lithium_polymer", true, ion) == B.lithiumNote, "登録と違う材質は危険物の注意だけ")
        check(note(.noBattery, nil, true, info()) == nil, "電池なしは出さない")

        // 危険物の登録が「不明」
        var unknownInfo = info(required: false, hazmat: "applicable", battery(included: false))
        unknownInfo.hazmatUnknown = true
        let chooseHazmat = "危険物に該当するかを選んでください。"

        let unknownNew = apply(unknownInfo, blank)
        check(unknownNew.hazmat == "unconfirmed" && !unknownNew.hazmatConfirmed, "不明: 新規は未選択")
        check(apply(unknownInfo, blank, new: false).hazmat == "unconfirmed", "不明: 編集の未確認は未選択")
        check(apply(unknownInfo, B.selectingHazmat("none", in: blank, info: nil), hazmatTouched: true).hazmat == "unconfirmed", "不明: 取得前に触っても未選択(新規)")
        check(apply(unknownInfo, blank, new: false, hazmatTouched: true).hazmat == "unconfirmed", "不明: 取得前に触っても未選択(編集)")
        let applicable = BatterySelection(hazmat: "applicable", choice: .noBattery, composition: nil)
        check(apply(unknownInfo, applicable).hazmat == "applicable" && apply(unknownInfo, applicable, new: false).hazmat == "applicable", "不明: 該当するはそのまま")
        let chosen = B.selectingHazmat("none", in: unknownNew, info: unknownInfo)
        check(chosen.hazmat == "none" && chosen.hazmatConfirmed, "不明: 該当しないを選ぶと確認済み")
        check(apply(unknownInfo, chosen, new: false) == chosen, "不明: 確認済みは保つ")
        check(apply(nil, chosen) == chosen, "不明: 取得失敗は変えない")
        check(B.selectingHazmat("none", in: chosen, info: nil).hazmatConfirmed, "不明: 同じ値の選び直しは保つ")
        let toApplicable = B.selectingHazmat("applicable", in: chosen, info: unknownInfo)
        check(toApplicable.hazmat == "applicable" && !toApplicable.hazmatConfirmed, "不明: 該当するへ変えたら確認済みでない")
        check(!B.selectingHazmat("none", in: toApplicable, info: nil).hazmatConfirmed, "不明: 不明と分かる前の選択は確認済みでない")
        check(!B.selectingHazmat("none", in: applicable, info: info(hazmat: "not_applicable")).hazmatConfirmed, "不明でなければ確認済みにしない")

        check(reason(hazmat: "unconfirmed", .noBattery) == chooseHazmat, "不明: 未選択は出品不可")
        check(reason(hazmat: "unconfirmed", nil, nil, info(battery(isBatteryProduct: true))) == chooseHazmat, "不明: 未選択を最初に判定")
        check(B.summary(hazmat: "unconfirmed", choice: .noBattery, composition: nil) == "確認してください", "不明: 要約")
        check(B.needsInput(hazmat: "unconfirmed", choice: .noBattery, composition: nil), "不明: 入力欄を開く")
        check(!B.needsInput(hazmat: "none", choice: .noBattery, composition: nil), "不明: 選んだら入力は要らない")
        check(bulk("unconfirmed", .noBattery, nil) == "仕入れ内容を開いて、危険物に該当するかを選んでください。", "一括: 危険物が未選択")

        let unknownJSON = json(B.declaration(hazmat: "none", choice: .noBattery, composition: nil, hazmatConfirmed: true))
        check(unknownJSON["hazmat"] as? String == "none" && unknownJSON["hazmatConfirmed"] as? Bool == true, "不明: 確認済みのJSON")
        check(json(.none)["hazmatConfirmed"] as? Bool == false, "未確認でもhazmatConfirmedを送る")
        check(!B.declaration(hazmat: "applicable", choice: .noBattery, composition: nil, hazmatConfirmed: true).hazmatConfirmed, "該当は確認済みを持たない")

        check(oldItem?.dgHazmatConfirmed == nil && oldItem?.dangerousGoods.hazmatConfirmed == false, "旧データは未確認")
        let confirmedItem = PurchaseListItem(asin: "A1", title: nil, imageUrl: nil, scannedCode: nil, isbn13: nil, salesRank: nil, dgHazmat: "none", dgHazmatConfirmed: true)
        let confirmedRound = try? JSONDecoder().decode(PurchaseListItem.self, from: JSONEncoder().encode(confirmedItem))
        check(confirmedRound?.dangerousGoods.hazmatConfirmed == true, "確認済みの保存の往復")
        let pendingItem = PurchaseListItem(asin: "A1", title: nil, imageUrl: nil, scannedCode: nil, isbn13: nil, salesRank: nil, dgHazmat: "unconfirmed")
        check(pendingItem.dangerousGoods.hazmat == "unconfirmed", "未選択は保存値を保つ")
        let oldDeclaration = decode(DangerousGoodsDeclaration.self, #"{"hazmat":"none","batteries":"none"}"#)
        check(oldDeclaration != nil && oldDeclaration?.hazmatConfirmed == false, "hazmatConfirmedの無い申告も読める")
        check(new != nil && new?.hazmatUnknown == nil, "古いサーバーの応答にhazmatUnknownは無い")
        check(decode(DangerousGoodsInfo.self, #"{"batteriesRequired":false,"hazmat":"applicable","hazmatUnknown":true,"productType":null,"caution":false}"#)?.hazmatUnknown == true, "hazmatUnknownを読める")

        if failures > 0 { exit(1) }
    }
}
