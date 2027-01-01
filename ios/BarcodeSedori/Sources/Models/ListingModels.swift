import Foundation

/// 出品フォームのコンディション(Listings Items APIのcondition_type値)。
/// 新品+中古4種の5種類(ユーザー指示により新品も選択可能)。
enum ListingConditionType: String, CaseIterable, Identifiable, Codable {
    case newNew = "new_new"
    case usedLikeNew = "used_like_new"
    case usedVeryGood = "used_very_good"
    case usedGood = "used_good"
    case usedAcceptable = "used_acceptable"

    var id: String { rawValue }

    /// 新品コンディションか(初期価格・出品者数の参照バケットの切替に使う)。
    var isNew: Bool { self == .newNew }

    /// 画面表示名(オファー一覧のconditionDisplayNameと同じ語彙)。
    var displayName: String {
        switch self {
        case .newNew: return "新品"
        case .usedLikeNew: return "ほぼ新品"
        case .usedVeryGood: return "非常に良い"
        case .usedGood: return "良い"
        case .usedAcceptable: return "可"
        }
    }

    /// OffersModels.Offer.condition正規化コードとの対応(初期価格の同コンディション検索に使う)。
    var offerConditionCode: String {
        switch self {
        case .newNew: return "new"
        case .usedLikeNew: return "like_new"
        case .usedVeryGood: return "very_good"
        case .usedGood: return "good"
        case .usedAcceptable: return "acceptable"
        }
    }
}

/// Keepa経路の/api/searchが返す手数料情報(カテゴリ紹介料率と成約料の有無)。旧サーバーではnil。
/// 成約料140円は日本ではメディア系(本・洋書・ミュージック・DVD/ビデオ・PCソフト)のみ。
struct FeeInfo: Codable, Equatable {
    /// カテゴリの販売手数料率(%)。取得できなければnil。
    let referralFeePercent: Double?
    /// 成約料の有無。true=メディア系、false=非メディア、nil=不明(不明時は書籍想定で140円を計上)。
    let hasClosingFee: Bool?
}

/// 新品/中古の最安値ペア。Keepa経路の送料込み最安値(landedPrices)と、
/// Keepaの最安値(prices.new/used。日本では送料込み)のフォールバック保持の両方に使う。
struct LandedPrices: Codable, Equatable {
    let new: Int?
    let used: Int?
}

/// 出品まわりの純粋ロジック(swiftc単体コンパイルで検証可能なようViewから分離)。
enum ListingModels {
    /// Keepa経路向けのフォールバック最安値。送料込み(landed)を優先し、無ければprices.new/used(日本のKeepaでは送料込みと実データで確認済み)を使う。
    /// SP-APIのオファー一覧が無い(未連携)ユーザーでも出品価格が空欄にならないようにするため。
    static func fallbackLowestPrice(
        landed: LandedPrices?,
        plain: LandedPrices?,
        condition: ListingConditionType
    ) -> Int? {
        let landedValue = condition.isNew ? landed?.new : landed?.used
        if let landedValue { return landedValue }
        return condition.isNew ? plain?.new : plain?.used
    }

    /// アプリ内の手数料概算(販売手数料 + 成約料 + 消費税)。円単位で四捨五入。
    /// - feeInfoがあれば紹介料率とカテゴリの成約料有無を反映する。成約料は`hasClosingFee != false`
    ///   (true/不明)で140円。feeInfo nilや料率nilは書籍想定(15.4%+140円)。
    /// - 販売手数料の計算基礎は出品価格+配送料。消費税は(販売手数料+成約料)の10%。
    static func estimateFees(
        price: Int,
        shipping: Int,
        feeInfo: FeeInfo?
    ) -> (referral: Int, closing: Int, tax: Int, total: Int, ratePercent: Double) {
        let rate = feeInfo?.referralFeePercent ?? 15.4
        let referral = Int((Double(price + shipping) * rate / 100).rounded())
        let closing = feeInfo?.hasClosingFee == false ? 0 : 140
        let tax = Int((Double(referral + closing) * 0.10).rounded())
        return (referral, closing, tax, referral + closing + tax, rate)
    }

    /// 同じコンディションのオファーの最安値(送料込みlanded)。該当が無ければnil。
    static func sameConditionLowestPrice(offers: OffersResult?, condition: ListingConditionType) -> Int? {
        let bucket = (condition.isNew ? offers?.new : offers?.used) ?? []
        return bucket
            .filter { $0.condition == condition.offerConditionCode }
            .compactMap { $0.landed }
            .min()
    }

    /// 新品/中古の2区分(バケット)だけで選ぶ最安値(送料込みlanded)。
    /// コンディションが新品なら新品バケット全体の最安landed、中古系4種なら中古バケット全体の
    /// 最安landedを返す(同コンディション細分での絞り込みはしない)。オファーが無ければnil。
    static func bucketLowestPrice(offers: OffersResult?, condition: ListingConditionType) -> Int? {
        let bucket = (condition.isNew ? offers?.new : offers?.used) ?? []
        return bucket.compactMap { $0.landed }.min()
    }

    /// 仕入れフォームの出品価格に自動入力する額。
    ///
    /// 最安値は次の順で選ぶ。
    /// 1. SP-APIオファーのうち同じコンディションの最安値(`ignoresConditionGrade`がオンなら飛ばす)
    /// 2. 同じ区分(新品/中古)のオファー全体の最安値
    /// 3. Keepaの値(landedPrices → prices)
    ///
    /// 自己発送では購入者が払う総額が「出品価格 + 配送料」になるため、競合の最安値
    /// (landed = 商品代 + 送料)と総額で並ぶには自分の配送料を引いた額を出す必要がある。
    /// この差し引きは設定「配送料を引いた最安値自動入力」がオンのときだけ行う(既定オフ)。
    ///
    /// 中古コンディションで中古の出品・価格が一切無い商品でも、新品の最安値を目安として入れる
    /// (中古は新品より高く売れないので、上限の目安になる。ユーザー要望2026-12-19)。
    /// フォールバック先の新品にも、通常と同じ配送料の差し引きを適用する。
    /// - Parameters:
    ///   - shippingIncome: 差し引く配送料。**FBA利用時は0を渡すこと**(Amazonが配送するため
    ///     出品者に配送料収入が無く、引くと実際より安い価格で出品してしまう)。
    ///   - subtractShipping: 設定トグルのオン/オフ。
    ///   - ignoresConditionGrade: 設定「コンディションを問わず最安値を自動入力」のオン/オフ。
    /// - Returns: 最安値が取れなければnil(従来どおり空欄のまま)。
    static func autoFillListingPrice(
        offers: OffersResult?,
        condition: ListingConditionType,
        shippingIncome: Int,
        subtractShipping: Bool,
        ignoresConditionGrade: Bool,
        landedPrices: LandedPrices? = nil,
        plainPrices: LandedPrices? = nil
    ) -> Int? {
        // 指定コンディションの最安値: SP-APIのオファー(同じコンディション → 区分全体)
        // → Keepa(landedPrices → prices)の順。
        func lowestPrice(for target: ListingConditionType) -> Int? {
            (ignoresConditionGrade ? nil : sameConditionLowestPrice(offers: offers, condition: target))
                ?? bucketLowestPrice(offers: offers, condition: target)
                ?? fallbackLowestPrice(landed: landedPrices, plain: plainPrices, condition: target)
        }
        // 中古の出品・価格がどこにも無いときは、新品の最安値を目安として使う。
        // 新品コンディションの挙動は変えない(新品→中古へは落とさない)。
        guard let lowest = lowestPrice(for: condition)
            ?? (condition.isNew ? nil : lowestPrice(for: .newNew))
        else { return nil }
        guard subtractShipping, shippingIncome > 0 else { return lowest }
        // 0円・負値はAmazonへ出品できず保存時のバリデーションでも弾かれるため、1円を下限にする。
        return max(1, lowest - shippingIncome)
    }
}

/// GET /api/listings/restrictions レスポンス。
struct ListingRestrictionsResult: Codable, Equatable {
    let restricted: Bool
    let message: String?
    /// Seller Centralの解除申請ページURL(制限ありでリンクが取れた場合のみ)。
    let approvalUrl: String?
}

/// POST /api/listings リクエストボディ。
struct ListingSubmissionRequest: Codable {
    let asin: String
    let sku: String
    let conditionType: String
    let price: Int
    let quantity: Int
    let conditionNote: String
    /// 'DEFAULT'(自己発送)| 'AMAZON_JP'(FBA)。省略時サーバー側はDEFAULT扱いだが、
    /// 一括出品(BulkListingViewModel)は常に明示的に送る。
    let fulfillmentChannel: String
    /// 危険物規制・電池の申告(FBAのときだけ送る。自己発送はnil=キーごと省略)。
    /// AmazonはFBA出品で「危険物規制」「電池本体、電池が必要な商品」を必須とするため。
    let dangerousGoods: DangerousGoodsDeclaration?
}

/// 危険物・電池の申告値。サーバーへは 'none'/'applicable'、'none'/'required' と、電池の付属の有無・材質で送る。
/// アプリから出品できるかはBatteryDeclarationが判定する。
struct DangerousGoodsDeclaration: Codable, Equatable {
    /// 'none' | 'applicable' | 'unconfirmed'(Amazonの登録が不明で未選択。サーバーへは送らない)。
    let hazmat: String
    let batteries: String
    /// 電池が付属・内蔵されるか。nil=「電池あり」で付属か別売りか未確認(送信時はキーごと省略)。
    let batteriesIncluded: Bool?
    /// 付属する電池の材質(付属のときだけ)。nilはキーごと省略。
    let cellComposition: String?
    /// カタログに無い項目の入力値(付属・内蔵のイオン系のときだけ。空でも付ける)。nilはキーごと省略。
    var batteryInput: BatteryInputPayload?
    /// Amazonの登録が「不明」と知ったうえで「該当しない」を選んだか。送信時は常に付ける。
    let hazmatConfirmed: Bool

    /// 既定(危険物に該当しない・電池なし)。旧データ(未保存=nil)もこの扱い。
    static let none = DangerousGoodsDeclaration(hazmat: "none", batteries: "none")

    /// 保存済みの選択値(nil=旧データ)から申告値を作る。
    init(
        hazmat: String?,
        batteries: String?,
        batteriesIncluded: Bool? = nil,
        cellComposition: String? = nil,
        hazmatConfirmed: Bool = false
    ) {
        self.hazmat = hazmat == "applicable" || hazmat == "unconfirmed" ? hazmat ?? "none" : "none"
        self.hazmatConfirmed = self.hazmat == "none" && hazmatConfirmed
        self.batteries = batteries == "required" ? "required" : "none"
        let included = self.batteries == "required" ? batteriesIncluded : false
        self.batteriesIncluded = included
        self.cellComposition = included == true ? cellComposition : nil
    }

    /// 電池・危険物のどちらかがありか。
    var hasDangerousGoods: Bool { hazmat == "applicable" || batteries == "required" }

    static let unsupportedMessage = "電池・危険物を含む商品はアプリからFBA出品できません。セラーセントラルから出品してください。"
    static let cautionMessage = "電池・危険物に該当しないか確認してください"

    /// カタログ情報から既定の選択を決める。ありと分かる場合だけ「あり」、それ以外(不明含む)は「なし」。
    static func defaults(from info: DangerousGoodsInfo?) -> DangerousGoodsDeclaration {
        DangerousGoodsDeclaration(
            hazmat: info?.hazmat == "applicable" ? "applicable" : "none",
            batteries: info?.batteriesRequired == true ? "required" : "none"
        )
    }

    /// 注意の1行を出すか。取得失敗(info==nil)は不明なので出す。
    static func shouldShowCaution(from info: DangerousGoodsInfo?) -> Bool {
        guard let info else { return true }
        return info.caution
    }
}

extension DangerousGoodsDeclaration {
    /// hazmatConfirmed の無い保存値も読めるようにする(extensionに置き、上のinitを残す)。
    init(from decoder: Decoder) throws {
        let values = try decoder.container(keyedBy: CodingKeys.self)
        hazmat = try values.decode(String.self, forKey: .hazmat)
        batteries = try values.decode(String.self, forKey: .batteries)
        batteriesIncluded = try values.decodeIfPresent(Bool.self, forKey: .batteriesIncluded)
        cellComposition = try values.decodeIfPresent(String.self, forKey: .cellComposition)
        batteryInput = try values.decodeIfPresent(BatteryInputPayload.self, forKey: .batteryInput)
        hazmatConfirmed = try values.decodeIfPresent(Bool.self, forKey: .hazmatConfirmed) ?? false
    }
}

/// 電力量・容量の単位。rawValueはサーバーへ送る名前。
enum BatteryEnergyUnit: String, Codable, CaseIterable {
    case milliampereHour = "milliampere_hour"
    case wattHours = "watt_hours"

    var symbol: String { self == .wattHours ? "Wh" : "mAh" }
}

/// カタログに無く、利用者が入力した電池の項目(端末に保存する値。範囲外も残す)。
struct BatteryInput: Codable, Equatable {
    var batteryCount: Int?
    var ionCells: Int?
    var energyValue: Double?
    var energyUnit: BatteryEnergyUnit = .milliampereHour
}

/// dangerousGoods.batteryInput の送る形。無い項目はキーごと省略する。
struct BatteryInputPayload: Codable, Equatable {
    struct Energy: Codable, Equatable {
        let value: Double
        let unit: BatteryEnergyUnit
    }

    var batteryCount: Int?
    var ionCells: Int?
    var energy: Energy?
}

/// GET /api/listings/dangerous-goods レスポンス(カタログ上の電池・危険物情報)。
struct DangerousGoodsInfo: Codable, Equatable {
    /// true=電池あり、false=なし、nil=カタログに情報なし。
    let batteriesRequired: Bool?
    /// 'applicable' | 'not_applicable' | nil(情報なし)。
    let hazmat: String?
    let productType: String?
    /// 電池を使いがちなカテゴリで情報が無いときtrue(「確認してください」を出す)。
    let caution: Bool
    /// 電池の詳しい情報。古いサーバーの応答には無いためnil。
    var battery: BatteryInfo?
    /// 危険物の登録が「不明」(このとき hazmat は 'applicable')。古いサーバーの応答には無いためnil。
    var hazmatUnknown: Bool?
}

/// GET /api/listings/dangerous-goods の battery。
struct BatteryInfo: Codable, Equatable {
    let included: Bool?
    let composition: String?
    /// "dry" | "lithium" | "unsupported" | nil。
    let kind: String?
    let weightGrams: Double?
    let energyWh: Double?
    /// 容量(mAh)。古いサーバーの応答には無いためnil。
    var capacityMah: Double? = nil
    let packaging: String?
    /// カタログに足りない項目名(日本語)。
    let missing: [String]
    /// 電池そのものが商品か。
    let isBatteryProduct: Bool
}

/// POST /api/listings レスポンス(SP-API putListingsItem応答の透過)。
struct ListingSubmissionResult: Codable, Equatable {
    let status: String?
    let submissionId: String?
    let issues: [ListingIssue]?

    struct ListingIssue: Codable, Equatable {
        let code: String?
        let message: String?
        let severity: String?
        let attributeNames: [String]?
    }

    /// 出品が受理されたか(非同期反映のため「受理」であって「完了」ではない)。
    var isAccepted: Bool {
        status?.uppercased() == "ACCEPTED"
    }

    /// INVALID時にそのまま表示するissues本文(日本語化はしない方針)。
    var issuesText: String {
        let messages = (issues ?? []).compactMap { $0.message }
        return messages.isEmpty ? "出品が受理されませんでした(status: \(status ?? "不明"))" : messages.joined(separator: "\n")
    }
}

/// GET /api/fees-estimate レスポンス。仕入れフォームの利益セクションが使う手数料内訳。
/// 金額はすべて整数円(サーバー側で四捨五入済み)。
struct FeesEstimateResult: Codable, Equatable {
    /// 手数料の内訳1行(販売手数料・カテゴリ成約料・消費税・FBA手数料など)。
    struct FeeLine: Codable, Equatable {
        /// 種別コード(referral/closing/tax/fba/other)。表示の出し分け・アイコン選択に使う。
        let type: String
        /// 画面表示名(サーバー側で日本語化済み)。
        let label: String
        let amount: Int
    }

    /// 手数料合計額(円)。
    let total: Int
    let breakdown: [FeeLine]
}
