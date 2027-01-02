import Foundation

/// バーコード種別。サーバーが自動判定して返す。CHANGES-v2.mdによりインストア系分類は廃止。
enum CodeType: String, Codable, Equatable {
    case isbn
    case jan
    case unresolved

    /// 商品バーコード(ISBN/JAN)として確定しているか
    var isProductCode: Bool {
        switch self {
        case .isbn, .jan:
            return true
        case .unresolved:
            return false
        }
    }
}

/// GET /api/search?code= のポイント情報
struct SearchPoints: Codable, Equatable {
    let cart: Int?
    let new: Int?
    let used: Int?
}

/// GET /api/search?code= の価格情報
struct SearchPrices: Codable, Equatable {
    let cart: Int?
    let new: Int?
    let used: Int?
    let points: SearchPoints?
}

/// GET /api/search の利益アラート用素材。旧サーバーではキーごと無いためnil。
struct ProfitInputs: Codable, Equatable {
    let listPrice: Int?
    let sellerCounts: ConditionCounts?
    let breakEven: ConditionBreakEven?
    /// 価格ごとの手数料表(検索タブの粗利表示に使う)。旧サーバーではキーが無いためnil。
    /// varにしているのは、メンバーワイズinitの既存呼び出しを変えずに済ませるため(既定nil)。
    var feeTable: [FeeEntry]? = nil

    /// FBA手数料の目安(税込み、円)。手数料表のFBAがある最初の行の差額。無い・0以下ならnil。
    var fbaFee: Int? {
        guard let entry = feeTable?.first(where: { $0.fba != nil }), let fba = entry.fba, fba > entry.fbm else {
            return nil
        }
        return fba - entry.fbm
    }

    struct ConditionCounts: Codable, Equatable {
        let new: Int?
        let used: Int?
    }
    /// breakEvenはサーバーが小数で返すためDouble(OffersModels.Offer.breakEvenと同じ理由)。
    struct ConditionBreakEven: Codable, Equatable {
        let new: Double?
        let used: Double?
    }
}

/// profitInputs.feeTableの1件。landed(送料込みの価格)で売れたときの手数料合計(税込み、円)。
struct FeeEntry: Codable, Equatable {
    let landed: Int
    /// 自己発送の手数料合計。
    let fbm: Int
    /// FBAの手数料合計。FBA手数料が分からないときはnil。
    let fba: Int?
    /// 概算かどうか。
    let estimated: Bool
}

/// GET /api/search?code= レスポンス
struct SearchResult: Codable, Equatable {
    let codeType: CodeType
    let asin: String?
    let title: String?
    let isbn13: String?
    let imageUrl: String?
    let salesRank: Int?
    /// 発売日(ISO日付文字列、例:"2019-05-30")。整形はアプリ側で行う。旧サーバー互換のためオプショナル。
    let releaseDate: String?
    /// 型番(SP-API経路のみ取得可能。Keepa経路は常にnil)。書籍には型番が無いためnilになる。
    /// リンクボタンの「型番で検索する」設定時のキーワードに使う(nilならタイトルへフォールバック)。
    let modelNumber: String?
    let prices: SearchPrices?
    /// オファー取得元("spapi"等)。CHANGES-v6.mdで追加。旧サーバー互換のためオプショナル。
    let source: String?
    /// SP-API経路は/api/search応答にオファー一覧を同梱する(別リクエストでの再取得はしない設計)。
    /// Keepa経路や旧サーバーではnil(オファーは取得されず、検索タブはロック表示にする)。
    let offers: OffersResult?
    /// 利益アラート判定用の素材(定価・出品者数・breakEven)。旧サーバーではキーごと無いためnil。
    let profitInputs: ProfitInputs?
    /// 無料枠ユニットの残量。Pro・SP-API連携済みには付かない(nil)。
    let quota: QuotaInfo?
    /// Keepaスロットルのデバッグ情報(X-Keepa-Debugヘッダー付きリクエスト時のみ非nil)。
    /// サーバー側キー名は"_keepaDebug"のためCodingKeysで対応させる。
    let keepaDebug: KeepaDebugInfo?
    /// Keepa経路のみ: 手数料概算用のカテゴリ情報。旧サーバー・SP-API経路ではnil。
    /// varにしているのは、メンバーワイズinitの既存呼び出しを変えずに済ませるため(既定nil)。
    var feeInfo: FeeInfo? = nil
    /// Keepa経路のみ: 送料込みの新品/中古最安値。旧サーバー・SP-API経路ではnil。
    var landedPrices: LandedPrices? = nil
    /// ブランド名。旧サーバー・旧キャッシュの応答には無いためOptional(既定nilはfeeInfoと同じ理由)。
    var brand: String? = nil

    private enum CodingKeys: String, CodingKey {
        case codeType, asin, title, isbn13, imageUrl, salesRank, releaseDate, modelNumber
        case prices, source, offers, profitInputs, quota, feeInfo, landedPrices, brand
        case keepaDebug = "_keepaDebug"
    }
}

/// Keepaスロットルの内部状態デバッグ情報(開発者向け。設計書:
/// docs/superpowers/specs/2026-08-02-keepa-token-depletion-design.md §2.1・§2.6)。
struct KeepaDebugInfo: Codable, Equatable {
    /// BYOキー使用時/キャッシュヒット時はその理由("byo"|"cache")。通常はnil。
    let bypass: String?
    /// acquireKeepaSlot呼び出しにかかった実測ミリ秒(BYO/キャッシュ時は0)。
    let waitedMs: Int
    /// acquireの結果(BYO/キャッシュ時はtrue固定)。
    let allowed: Bool
    /// 拒否理由("exhausted")。許可時・BYO・キャッシュ時はnil。
    let reason: String?
    let snapshot: Snapshot?

    struct Snapshot: Codable, Equatable {
        let tokensEstimate: Double
        let capacity: Int
        let consumeRatePerMin: Int
        let refillPerMin: Int
    }
}

/// POST /api/keepa-throttle-demo/seed の応答(開発者向けデモモード)。
/// 'demo'インスタンス(本番の共有'global'とは隔離)へ注入した後のスナップショットを返す。
struct KeepaThrottleDemoSeedResult: Codable, Equatable {
    let ok: Bool
    let snapshot: KeepaDebugInfo.Snapshot?
}

/// POST /api/admin/quota-reset の応答(開発者向け: 無料枠クォータのリセット)。
struct AdminQuotaResetResult: Codable, Equatable {
    let ok: Bool
    let quota: QuotaInfo
}

/// 無料枠ユニットモデル(Phase B)の残量情報。/api/search・/api/graph-data・/api/quota が返す。
/// サーバーが状況により形の異なるJSONを返し得るため、全フィールドをOptionalにしておく。
struct QuotaInfo: Codable, Equatable {
    let unitsRemaining: Int?
    let baseRemaining: Int?
    let unitsUsed: Int?
    let adGrantsToday: Int?
    let adAvailable: Bool?
    let capReached: Bool?
    let limit: Int?
    /// Pro・deviceId無し等、無制限のとき true。
    let unlimited: Bool?
    /// サーバー障害等で残量が不明のとき true。この場合クライアントはローカルの残量を維持する。
    let unknown: Bool?
    /// 現在サーバーが適用している無料枠の設定値。GET /api/quota の応答にのみ含まれる
    /// (他のエンドポイントに付随するquotaでは nil)。
    let limits: QuotaLimitsInfo?
}

/// 無料枠ユニットモデルの3設定。サーバー側はKV(ADS_CONFIG namespace の quota-limits キー)で
/// これらを可変にしているため、アプリは「無料は1日◯回まで」等の文言をこの値から組み立てる。
/// 未取得(起動直後・オフライン等)のときは ScanQuotaStore 側の既定値へフォールバックする。
struct QuotaLimitsInfo: Codable, Equatable {
    /// 広告なしで使える1日の基本回数。
    let baseDailyUnits: Int?
    /// 広告1本あたりの追加回数。
    let unitsPerAd: Int?
    /// 1日の上限。
    let maxDailyUnits: Int?
}

/// サーバーエラーレスポンス(想定: {"error": "..."} 形式にも対応できるよう緩めに定義)
struct APIErrorResponse: Codable {
    let error: String?
    let message: String?
}

/// GET /api/spapi/test レスポンス
struct SpApiTestResult: Codable, Equatable {
    let ok: Bool
    let message: String?
}

/// GET /api/keepa-test レスポンス(利用者自身のKeepa APIキーの疎通確認)。
struct KeepaTestResult: Codable, Equatable {
    let ok: Bool
    let tokensLeft: Int?
    let message: String?
}
