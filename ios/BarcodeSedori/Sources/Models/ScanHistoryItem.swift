import Foundation

/// 「商品」タブに表示するスキャン履歴の1件。
/// 検索結果(SearchResult)にスキャン時刻とスキャンしたコードそのものを付与して保存する。
struct ScanHistoryItem: Codable, Equatable, Identifiable {
    let id: UUID
    let scannedAt: Date
    let scannedCode: String
    let codeType: CodeType
    let asin: String?
    let title: String?
    let isbn13: String?
    let imageUrl: String?
    let salesRank: Int?
    let prices: SearchPrices?
    /// 定価(税込・円)。旧形式で保存された履歴データにはこのキーが存在しないため、Optionalで後方互換を保つ。
    var listPrice: Int?
    /// 発売日(ISO日付文字列)。旧形式で保存された履歴データにはこのキーが存在しないため、Optionalで後方互換を保つ。
    var releaseDate: String?
    /// ブランド名。旧形式の履歴にはこのキーが無いためOptional。
    var brand: String?
    /// 新品/中古の出品者数(profitInputs.sellerCounts)。Keepa経路ではオファー一覧(offersResult)が
    /// 無いため、商品詳細のオファーカードで出品者数を出すにはこの値が要る(検索画面は
    /// SearchTabViewModel.newSellerCountで同じフォールバックをしている)。listPriceと同じく
    /// profitInputsから必要な部分だけ取り出して保存する。
    /// 旧形式で保存された履歴データにはこのキーが存在しないため、Optionalで後方互換を保つ。
    var sellerCounts: ProfitInputs.ConditionCounts?
    /// 検索タブで/api/searchの応答に同梱されたオファー一覧(SP-API経路のみ)をそのまま保存する。
    /// 商品タブ(履歴)からの詳細表示はAPIを再度呼ばず、この保存済みデータのみで描画する。
    /// 旧形式で保存された履歴データにはこのキーが存在しないため、Optionalにして後方互換を保つ
    /// (自動合成のDecodableはOptionalプロパティのキー欠如を許容するため、旧データも履歴が消えずに読める)。
    var offersResult: OffersResult?
    /// スキャン時点で利益アラートの条件に該当したか。
    /// 判定に使うbreakEven(損益分岐点)は履歴に保存していないため表示時の再計算ができず、
    /// スキャン時の判定結果をここに記録する。したがってこれは「スキャン当時の設定・価格で
    /// 条件を満たしていた」という記録であり、現在の相場や設定での再判定結果ではない。
    /// 旧データとの互換性のためOptional(nil = 判定なし。非Proユーザーや導入前のデータ)。
    var profitAlertTriggered: Bool?

    init(
        id: UUID = UUID(),
        scannedAt: Date = Date(),
        scannedCode: String,
        result: SearchResult,
        offersResult: OffersResult? = nil,
        profitAlertTriggered: Bool? = nil
    ) {
        self.id = id
        self.scannedAt = scannedAt
        self.scannedCode = scannedCode
        self.codeType = result.codeType
        self.asin = result.asin
        self.title = result.title
        self.isbn13 = result.isbn13
        self.imageUrl = result.imageUrl
        self.salesRank = result.salesRank
        self.prices = result.prices
        self.listPrice = result.profitInputs?.listPrice
        self.releaseDate = result.releaseDate
        self.brand = result.brand
        self.sellerCounts = result.profitInputs?.sellerCounts
        self.offersResult = offersResult
        self.profitAlertTriggered = profitAlertTriggered
    }
}
