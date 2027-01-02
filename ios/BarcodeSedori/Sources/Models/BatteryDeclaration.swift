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
    /// 危険物の登録が「不明」と知ったうえで「該当しない」を選んだか。
    var hazmatConfirmed = false
}

/// カタログに無いときにアプリで入力できる項目。rawValueはサーバーの battery.missing の項目名。
enum BatteryInputField: String, CaseIterable {
    case batteryCount = "電池の種類と数"
    case ionCells = "リチウムイオン電池の数"
    case energy = "電力量"

    /// 入力欄の名前。
    var label: String {
        switch self {
        case .batteryCount: return "電池の数"
        case .ionCells: return "セルの数"
        case .energy: return "容量・電力量"
        }
    }
}

/// 電池の申告の自動選択・出品可否の判定・表示文(画面に依存しない純粋な処理)。
enum BatteryDeclaration {
    static let hazmatMessage = "危険物に該当する商品はアプリからFBA出品できません。セラーセントラルから出品してください。"
    static let batteryProductMessage = "電池そのものの商品はアプリからFBA出品できません。セラーセントラルから出品してください。"
    static let hazmatUnconfirmedMessage = "危険物に該当するかを選んでください。"
    static let hazmatUnknownNote = "Amazonの商品情報では、危険物に該当するか「不明」です。メーカーの情報などで確かめてから選んでください。"
    static let unconfirmedMessage = "電池が付属するか、別売りかを選んでください。"
    static let missingCompositionMessage = "電池の材質を選んでください。"
    static let mismatchMessage = "電池の材質がAmazonの商品情報と違います。実物を確認してください。"
    static let notRegisteredMessage = "Amazonに電池の情報が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。"
    static let unsupportedKindMessage = "この種類の電池はアプリからFBA出品できません。セラーセントラルから出品してください。"
    static let bulkConfirmMessage = "仕入れ内容を開いて電池の情報を確認してください。"
    static let bulkHazmatConfirmMessage = "仕入れ内容を開いて、危険物に該当するかを選んでください。"
    static let bulkUnansweredMessage = "仕入れ内容を開いて、危険物・電池を確認してください。"
    static let bulkUnansweredFetchFailedMessage = "Amazonの商品情報を取得できませんでした。時間をおいてもう一度出品するか、" + bulkUnansweredMessage
    static let filledFromCatalogNote = "上記はAmazonの商品情報から入力しました。実物と違うときは直してください。"
    /// リチウムは登録値を送り、アプリでは直せないため、別の文にする。
    static let lithiumSourceNote = "上記はAmazonの商品情報です。実物と違うときは、セラーセントラルから出品してください。"
    static let missingInputNote = "情報がない項目は、本体や説明書を見て下に入力してください。"
    static let lithiumNote = "リチウム電池の商品は、Amazonで危険物に分類されることがあり、納品先が限られる場合があります。"
    static let catalogUsesBatteryNote = "Amazonの商品情報では電池を使う商品です。「なし」のままではアプリからFBA出品できません。"
    static let fetchFailedMessage = "Amazonから電池の情報を取得できませんでした。時間をおいてもう一度お試しください。"
    static let lithiumSeparateMessage = "Amazonの商品情報ではリチウム電池が付属する商品です。「別売り」のままではアプリからFBA出品できません。"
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
        "lithium_phosphate": "リン酸鉄リチウム",
        "lithium_cobalt": "コバルト酸リチウム",
        "lithium_nickel_cobalt_aluminum": "リチウムイオン(NCA)",
        "lithium_nickel_manganese_cobalt": "リチウムイオン(NMC)",
        "lithium_titanate": "チタン酸リチウム",
        "lithium_manganese_dioxide": "二酸化マンガンリチウム",
        "lithium_thionyl_chloride": "塩化チオニルリチウム",
        "lithium_air": "リチウム空気",
        "zinc": "亜鉛",
        "zinc_chloride": "塩化亜鉛",
        "nickel_oxyhydroxide": "オキシ水酸化ニッケル",
        "nickel_zinc": "ニッケル亜鉛",
    ]
    // 分類はサーバー(server/src/batteryDeclaration.js)と揃える。表示名が無い材質は受け取った値のまま出す。
    private static let dryCompositions: Set<String> = [
        "alkaline", "manganese", "zinc", "zinc_carbon", "zinc_chloride", "NiMh", "NiCAD",
        "nickel_oxyhydroxide", "nickel_zinc", "silver_oxide", "zinc_air",
    ]
    private static let ionCompositions: Set<String> = [
        "lithium_ion", "lithium_polymer", "lithium_cobalt", "lithium_nickel_cobalt_aluminum",
        "lithium_nickel_manganese_cobalt", "lithium_phosphate", "lithium_titanate",
    ]
    private static let lithiumCompositions: Set<String> = ionCompositions.union([
        "lithium", "lithium_metal", "lithium_manganese_dioxide", "lithium_thionyl_chloride", "lithium_air",
    ])
    private static let countRange = 1...20

    private static func energyRange(_ unit: BatteryEnergyUnit) -> ClosedRange<Double> {
        unit == .wattHours ? 0.01...100 : 1...30000
    }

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
        if info.hazmatUnknown == true {
            // 「不明」は該当にせず、確認していない「該当しない」は未選択に戻して選んでもらう。
            if result.hazmat == "none", !result.hazmatConfirmed { result.hazmat = "unconfirmed" }
        } else if isNewItem, !hazmatTouched, info.hazmat == "applicable" {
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

    /// 危険物を選んだ後の状態。確認済みになるのは、登録が「不明」と分かった後に「該当しない」を選んだときだけ。
    static func selectingHazmat(
        _ value: String,
        in selection: BatterySelection,
        info: DangerousGoodsInfo?
    ) -> BatterySelection {
        var result = selection
        result.hazmat = value
        result.hazmatConfirmed = value == "none"
            && (info?.hazmatUnknown == true || (selection.hazmat == "none" && selection.hazmatConfirmed))
        return result
    }

    /// 入力欄の下の注記。出すものが無ければnil。
    static func note(selection: BatterySelection, info: DangerousGoodsInfo?) -> String? {
        var notes: [String] = []
        let composition = selection.composition
        // 材質が登録に無い・登録と違うときは、Amazonの情報とは言わない。
        let matchesComposition = composition != nil && composition == info?.battery?.composition
        if selection.choice == .included, isLithium(composition) {
            if matchesComposition { notes.append(lithiumSourceNote) }
            notes.append(lithiumNote)
        } else if selection.filledFromCatalog, let info,
                  let choice = selection.choice, choice != .noBattery, choice == catalogChoice(from: info),
                  choice != .included || matchesComposition {
            notes.append(filledFromCatalogNote)
        }
        return notes.isEmpty ? nil : notes.joined()
    }

    /// 利用者の入力が要るか(危険物が未選択、付属・別売りが未確認、または付属で材質なし)。
    static func needsInput(hazmat: String = "none", choice: BatteryChoice?, composition: String?) -> Bool {
        hazmat == "unconfirmed" || choice == nil || (choice == .included && composition == nil)
    }

    /// 出す入力欄。付属・内蔵のイオン系で材質がカタログと同じ、かつ不足がすべて入力できる項目のときだけ。
    static func inputFields(
        hazmat: String,
        choice: BatteryChoice?,
        composition: String?,
        info: DangerousGoodsInfo?
    ) -> [BatteryInputField] {
        guard hazmat != "applicable", choice == .included,
              let composition, ionCompositions.contains(composition),
              let battery = info?.battery, battery.composition == composition,
              !battery.isBatteryProduct, battery.kind != "unsupported",
              battery.missing.allSatisfy({ BatteryInputField(rawValue: $0) != nil })
        else { return [] }
        return BatteryInputField.allCases.filter { battery.missing.contains($0.rawValue) }
    }

    /// 出ている欄の未入力・範囲外の文言。そろっていればnil。
    static func inputError(fields: [BatteryInputField], input: BatteryInput) -> String? {
        var empty: [String] = []
        var outOfRange: [String] = []
        for field in fields {
            let name = "「\(field.label)」"
            switch field {
            case .batteryCount, .ionCells:
                guard let value = field == .batteryCount ? input.batteryCount : input.ionCells else {
                    empty.append(name)
                    continue
                }
                if !countRange.contains(value) {
                    outOfRange.append("\(name)は\(countRange.lowerBound)〜\(countRange.upperBound)で入力してください。")
                }
            case .energy:
                guard let value = input.energyValue else {
                    empty.append(name)
                    continue
                }
                if !energyRange(input.energyUnit).contains(value) {
                    let range = input.energyUnit == .wattHours ? "0.01〜100" : "1〜30000"
                    outOfRange.append("\(name)は\(range)\(input.energyUnit.symbol)で入力してください。")
                }
            }
        }
        let emptyText = empty.isEmpty ? "" : empty.joined() + "を入力してください。"
        let text = emptyText + outOfRange.joined()
        return text.isEmpty ? nil : text
    }

    /// アプリからFBA出品できない理由。出品できればnil。
    /// catalogChecked=false(取得前・取得しない)の間は、カタログと突き合わせる理由を出さない。
    static func blockReason(
        hazmat: String,
        choice: BatteryChoice?,
        composition: String?,
        info: DangerousGoodsInfo?,
        catalogChecked: Bool,
        input: BatteryInput = BatteryInput()
    ) -> String? {
        if hazmat == "unconfirmed" { return hazmatUnconfirmedMessage }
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
            let fields = inputFields(hazmat: hazmat, choice: choice, composition: composition, info: info)
            if !fields.isEmpty { return inputError(fields: fields, input: input) }
            let names = missing.map { "「\($0)」" }.joined()
            return "Amazonに\(names)が登録されていないため、アプリからFBA出品できません。セラーセントラルから出品してください。"
        }
        return nil
    }

    /// 仕入れ内容の1行の要約。
    static func summary(
        hazmat: String,
        choice: BatteryChoice?,
        composition: String?,
        needsBatteryInput: Bool = false
    ) -> String {
        if hazmat == "applicable" { return "危険物に該当" }
        if hazmat == "unconfirmed" || needsBatteryInput { return "確認してください" }
        switch choice {
        case .noBattery: return "電池なし"
        case .separate: return "電池は別売り"
        case .included:
            guard let composition else { return "確認してください" }
            return "\(displayName(of: composition))・付属"
        case nil: return "確認してください"
        }
    }

    /// 「電池の詳細」の表示(例: 12.67g・2.98Wh)。WhがあればmAhより優先する。値が無ければnil。
    static func detailText(weightGrams: Double?, energyWh: Double?, capacityMah: Double? = nil) -> String? {
        let formatter = NumberFormatter()
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.minimumIntegerDigits = 1
        formatter.maximumFractionDigits = 3
        let energy: (Double?, String) = energyWh != nil ? (energyWh, "Wh") : (capacityMah, "mAh")
        let parts = [(weightGrams, "g"), energy].compactMap { value, unit -> String? in
            guard let value, let text = formatter.string(from: NSNumber(value: value)) else { return nil }
            return text + unit
        }
        return parts.isEmpty ? nil : parts.joined(separator: "・")
    }

    /// 入力欄の文字列を整数にする。空や整数でないものはnil。
    static func parseCount(_ text: String) -> Int? {
        Int(text.trimmingCharacters(in: .whitespaces))
    }

    /// 入力欄の文字列を数にする。空や数でないものはnil。
    static func parseNumber(_ text: String, decimalSeparator: String) -> Double? {
        let normalized = text.trimmingCharacters(in: .whitespaces)
            .replacingOccurrences(of: decimalSeparator, with: ".")
        guard let value = Double(normalized), value.isFinite else { return nil }
        return value
    }

    /// 保存値を入力欄の文字列にする(桁区切りなし)。
    static func numberText(_ value: Double?, decimalSeparator: String) -> String {
        guard let value else { return "" }
        let text = String(value)
        return (text.hasSuffix(".0") ? String(text.dropLast(2)) : text)
            .replacingOccurrences(of: ".", with: decimalSeparator)
    }

    /// 送る入力値。付属・内蔵のイオン系でなければnil。範囲外の値は含めない。
    private static func payload(
        choice: BatteryChoice?,
        composition: String?,
        input: BatteryInput?
    ) -> BatteryInputPayload? {
        guard choice == .included, let composition, ionCompositions.contains(composition) else { return nil }
        var result = BatteryInputPayload()
        guard let input else { return result }
        result.batteryCount = input.batteryCount.flatMap { countRange.contains($0) ? $0 : nil }
        result.ionCells = input.ionCells.flatMap { countRange.contains($0) ? $0 : nil }
        if let value = input.energyValue, energyRange(input.energyUnit).contains(value) {
            result.energy = .init(value: value, unit: input.energyUnit)
        }
        return result
    }

    /// 保存済みの申告に入力値を付ける(一括出品の送信用)。
    static func withInput(_ declaration: DangerousGoodsDeclaration, _ input: BatteryInput?) -> DangerousGoodsDeclaration {
        var result = declaration
        result.batteryInput = payload(
            choice: declaration.batteryChoice, composition: declaration.cellComposition, input: input
        )
        return result
    }

    /// 保存・送信する申告値。
    static func declaration(
        hazmat: String,
        choice: BatteryChoice?,
        composition: String?,
        input: BatteryInput? = nil,
        hazmatConfirmed: Bool = false
    ) -> DangerousGoodsDeclaration {
        let included: Bool?
        switch choice {
        case .noBattery, .separate: included = false
        case .included: included = true
        case nil: included = nil
        }
        return withInput(DangerousGoodsDeclaration(
            hazmat: hazmat,
            batteries: choice == .noBattery ? "none" : "required",
            batteriesIncluded: included,
            cellComposition: composition,
            hazmatConfirmed: hazmatConfirmed
        ), input)
    }

    /// 一括出品でサーバーを呼ばずに失敗にする理由。送るならnil。
    static func bulkBlockReason(_ declaration: DangerousGoodsDeclaration) -> String? {
        if declaration.hazmat == "applicable" { return hazmatMessage }
        if declaration.hazmat == "unconfirmed" { return bulkHazmatConfirmMessage }
        if needsInput(choice: declaration.batteryChoice, composition: declaration.cellComposition) {
            return bulkConfirmMessage
        }
        return nil
    }

    /// 危険物・電池が未回答の商品を、一括出品で「該当しない・電池なし」として送らない理由。送ってよければnil。
    /// 電池・危険物の登録が少しでもあるとき、電池を使いがちな種類で登録が無いとき、取得失敗(info==nil)は止める。
    static func unansweredBulkBlockReason(_ info: DangerousGoodsInfo?) -> String? {
        guard let info else { return bulkUnansweredFetchFailedMessage }
        let hasBattery = catalogUsesBattery(info)
            || info.battery?.composition != nil
            || info.battery?.isBatteryProduct == true
        let isHazmat = info.hazmat == "applicable" || info.hazmatUnknown == true
        return hasBattery || isHazmat || info.caution ? bulkUnansweredMessage : nil
    }
}

extension DangerousGoodsDeclaration {
    /// 保存値が表す電池の選択。「電池あり」で付属の有無が無いもの(旧データ)はnil=未確認。
    var batteryChoice: BatteryChoice? {
        guard batteries == "required" else { return .noBattery }
        return batteriesIncluded.map { $0 ? .included : .separate }
    }
}
