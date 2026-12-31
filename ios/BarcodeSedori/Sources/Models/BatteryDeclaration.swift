import Foundation

/// 仕入れ内容で選ぶ電池の扱い。「付属か別売りか未確認」はnilで表す。
/// (`none`という名前はOptional.noneと紛れるため使わない。)
enum BatteryChoice: String, CaseIterable {
    case noBattery
    case separate
    case included

    var displayName: String {
        switch self {
        case .noBattery: return "なし"
        case .separate: return "別売り"
        case .included: return "付属・内蔵"
        }
    }
}

/// 仕入れ内容の危険物・電池の選択状態。
struct BatterySelection: Equatable {
    var hazmat: String
    var choice: BatteryChoice?
    var composition: String?
    /// カタログの値(電池あり)を選択に入れたか。
    var filledFromCatalog = false
}

/// 電池の申告の自動選択・出品可否の判定・表示文(画面に依存しない純粋な処理)。
enum BatteryDeclaration {
    static let hazmatMessage = "危険物に該当する商品はアプリからFBA出品できません。セラーセントラルから出品してください。"
    static let batteryProductMessage = "電池そのものの商品はアプリからFBA出品できません。セラーセントラルから出品してください。"
    static let unconfirmedMessage = "電池が付属するか、別売りかを選んでください。"
    static let missingCompositionMessage = "電池の材質を選んでください。"
    static let mismatchMessage = "電池の材質がAmazonの登録と違います。実物を確認してください。"
    static let notRegisteredMessage = "Amazonに電池の情報が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。"
    static let unsupportedKindMessage = "この種類の電池はアプリからFBA出品できません。セラーセントラルから出品してください。"
    static let bulkConfirmMessage = "仕入れ内容を開いて電池の情報を確認してください。"
    static let filledFromCatalogNote = "Amazonの登録情報から入れました。実物と違うときは直してください。"
    static let lithiumNote = "リチウム電池の商品は、Amazonで危険物に分類されることがあり、納品先が限られる場合があります。"
    static let catalogUsesBatteryNote = "Amazonの登録では電池を使う商品です。「なし」のままではアプリからFBA出品できません。"
    static let fetchFailedMessage = "Amazonから電池の情報を取得できませんでした。時間をおいてもう一度お試しください。"
    static let lithiumSeparateMessage = "Amazonの登録ではリチウム電池が付属する商品です。「別売り」のままではアプリからFBA出品できません。"
    static let lithiumListedNotice = "リチウム電池の商品は、納品する前にセラーセントラルの「危険物の分類を管理」でASINを確認してください。"

    private static let compositionNames: [String: String] = [
        "alkaline": "アルカリ",
        "manganese": "マンガン",
        "NiMh": "ニッケル水素",
        "NiCAD": "ニカド",
        "zinc_carbon": "マンガン(亜鉛炭素)",
        "silver_oxide": "酸化銀",
        "zinc_air": "空気亜鉛",
        "lithium_ion": "リチウムイオン",
        "lithium_polymer": "リチウムポリマー",
        "lithium_metal": "リチウム金属",
        "lithium": "リチウム",
    ]
    // 分類はサーバー(server/src/batteryDeclaration.js)と揃える。表示名が無い材質は受け取った値のまま出す。
    private static let dryCompositions: Set<String> = [
        "alkaline", "manganese", "zinc", "zinc_carbon", "zinc_chloride", "NiMh", "NiCAD",
        "nickel_oxyhydroxide", "nickel_zinc", "silver_oxide", "zinc_air",
    ]
    private static let lithiumCompositions: Set<String> = [
        "lithium", "lithium_ion", "lithium_polymer", "lithium_cobalt", "lithium_nickel_cobalt_aluminum",
        "lithium_nickel_manganese_cobalt", "lithium_phosphate", "lithium_titanate",
        "lithium_metal", "lithium_manganese_dioxide", "lithium_thionyl_chloride", "lithium_air",
    ]
    private static let selectableCompositions = [
        "alkaline", "manganese", "NiMh", "lithium_ion", "lithium_polymer", "lithium_metal",
    ]

    static func displayName(of composition: String) -> String {
        compositionNames[composition] ?? composition
    }

    static func isLithium(_ composition: String?) -> Bool {
        composition.map(lithiumCompositions.contains) ?? false
    }

    /// 材質のメニューの選択肢。カタログや保存済みの材質が無ければ先頭に足す。
    static func compositionOptions(catalog: String?, saved: String?) -> [String] {
        var options = selectableCompositions
        for value in [saved, catalog].compactMap({ $0 }) where !options.contains(value) {
            options.insert(value, at: 0)
        }
        return options
    }

    /// カタログから決める電池の選択。nilは「電池ありだが付属か別売りか不明」。
    static func catalogChoice(from info: DangerousGoodsInfo) -> BatteryChoice? {
        if info.battery?.included == true { return .included }
        guard info.batteriesRequired == true else { return .noBattery }
        return info.battery?.included == false ? .separate : nil
    }

    static func catalogUsesBattery(_ info: DangerousGoodsInfo?) -> Bool {
        info?.batteriesRequired == true || info?.battery?.included == true
    }

    /// カタログの取得結果を選択に反映する。利用者が触った欄は上書きしない。
    /// 編集(isNewItem=false)では保存済みの選択を変えず、「未確認」にだけカタログの値を入れる。
    static func applyingCatalog(
        _ info: DangerousGoodsInfo?,
        to selection: BatterySelection,
        isNewItem: Bool,
        hazmatTouched: Bool,
        batteryTouched: Bool
    ) -> BatterySelection {
        guard let info else { return selection }
        var result = selection
        if isNewItem, !hazmatTouched, info.hazmat == "applicable" {
            result.hazmat = "applicable"
        }
        let choice = catalogChoice(from: info)
        let composition = info.battery?.composition
        if batteryTouched {
            // 先に「付属」を選んでいて材質が空なら、材質だけ入れる。
            if result.choice == .included, result.composition == nil { result.composition = composition }
        } else if isNewItem {
            result.choice = choice
            result.composition = composition
            result.filledFromCatalog = catalogUsesBattery(info)
        } else if result.choice == nil, choice == .separate || choice == .included {
            // 「電池あり」で保存した旧データ。カタログに根拠が無いときは「なし」へ変えず未確認のまま残す。
            result.choice = choice
            result.composition = result.composition ?? composition
            result.filledFromCatalog = true
        }
        return result
    }

    /// 利用者の入力が要るか(付属・別売りが未確認、または付属で材質なし)。
    static func needsInput(choice: BatteryChoice?, composition: String?) -> Bool {
        choice == nil || (choice == .included && composition == nil)
    }

    /// アプリからFBA出品できない理由。出品できればnil。
    /// catalogChecked=false(取得前・取得しない)の間は、カタログと突き合わせる理由を出さない。
    static func blockReason(
        hazmat: String,
        choice: BatteryChoice?,
        composition: String?,
        info: DangerousGoodsInfo?,
        catalogChecked: Bool
    ) -> String? {
        if hazmat == "applicable" { return hazmatMessage }
        let battery = info?.battery
        if battery?.isBatteryProduct == true { return batteryProductMessage }
        guard let choice else { return unconfirmedMessage }
        if choice == .separate, battery?.included == true,
           battery?.kind == "lithium" || isLithium(battery?.composition) {
            return lithiumSeparateMessage
        }
        guard choice == .included else { return nil }
        guard let composition else { return missingCompositionMessage }

        let catalog = battery?.composition
        let catalogKind = composition == catalog ? battery?.kind : nil
        let isChosenLithium = catalogKind.map { $0 == "lithium" } ?? isLithium(composition)
        let isKnown = dryCompositions.contains(composition) || lithiumCompositions.contains(composition)
        if catalogKind == "unsupported" || (catalogKind == nil && !isKnown) { return unsupportedKindMessage }
        guard catalogChecked else { return nil }

        if isLithium(catalog) || battery?.kind == "lithium", composition != catalog {
            return mismatchMessage
        }
        guard isChosenLithium else { return nil }
        guard info != nil else { return fetchFailedMessage }
        guard catalog != nil else { return notRegisteredMessage }
        if composition != catalog { return mismatchMessage }
        if let missing = battery?.missing, !missing.isEmpty {
            let names = missing.map { "「\($0)」" }.joined()
            return "Amazonに\(names)が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。"
        }
        return nil
    }

    /// 仕入れ内容の1行の要約。
    static func summary(hazmat: String, choice: BatteryChoice?, composition: String?) -> String {
        if hazmat == "applicable" { return "危険物に該当" }
        switch choice {
        case .noBattery: return "電池なし"
        case .separate: return "電池は別売り"
        case .included:
            guard let composition else { return "確認してください" }
            return "\(displayName(of: composition))・付属"
        case nil: return "確認してください"
        }
    }

    /// 「電池の詳細」の表示(例: 12.67g・2.98Wh)。値が無ければnil。
    static func detailText(weightGrams: Double?, energyWh: Double?) -> String? {
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.minimumIntegerDigits = 1
        formatter.maximumFractionDigits = 3
        let parts = [(weightGrams, "g"), (energyWh, "Wh")].compactMap { value, unit -> String? in
            guard let value, let text = formatter.string(from: NSNumber(value: value)) else { return nil }
            return text + unit
        }
        return parts.isEmpty ? nil : parts.joined(separator: "・")
    }

    /// 保存・送信する申告値。
    static func declaration(hazmat: String, choice: BatteryChoice?, composition: String?) -> DangerousGoodsDeclaration {
        let included: Bool?
        switch choice {
        case .noBattery, .separate: included = false
        case .included: included = true
        case nil: included = nil
        }
        return DangerousGoodsDeclaration(
            hazmat: hazmat,
            batteries: choice == .noBattery ? "none" : "required",
            batteriesIncluded: included,
            cellComposition: composition
        )
    }

    /// 一括出品でサーバーを呼ばずに失敗にする理由。送るならnil。
    static func bulkBlockReason(_ declaration: DangerousGoodsDeclaration) -> String? {
        if declaration.hazmat == "applicable" { return hazmatMessage }
        if needsInput(choice: declaration.batteryChoice, composition: declaration.cellComposition) {
            return bulkConfirmMessage
        }
        return nil
    }
}

extension DangerousGoodsDeclaration {
    /// 保存値が表す電池の選択。「電池あり」で付属の有無が無いもの(旧データ)はnil=未確認。
    var batteryChoice: BatteryChoice? {
        guard batteries == "required" else { return .noBattery }
        return batteriesIncluded.map { $0 ? .included : .separate }
    }
}
