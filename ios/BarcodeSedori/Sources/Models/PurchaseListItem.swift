import Foundation

/// 「仕入れ」タブに表示する仕入れリストの1件(Phase 1b)。
/// 保存は端末ローカルのみ(スキャン履歴と同じDocuments配下JSON方式)。サーバーには置かない
/// (プライバシーポリシー「履歴は端末内のみ」と整合させるため)。
struct PurchaseListItem: Codable, Equatable, Identifiable {
    let id: UUID
    let addedAt: Date
    /// 出品対象のASIN。ASINが無い商品は仕入れリストに追加できない(追加ボタン自体を出さない)。
    let asin: String
    let title: String?
    let imageUrl: String?
    /// スキャンしたコード(検索カード経由)。商品詳細経由はjanCodeを入れる。表示用。
    let scannedCode: String?
    let isbn13: String?
    let salesRank: Int?
    /// 定価(税込・円)。仕入れ内容画面の「定価」に出す。追加時に検索結果から引き継ぐ。
    var listPrice: Int?
    /// 発売日(ISO日付文字列、例 "2025-06-17")。仕入れ内容画面の「発売日」に出す。
    var releaseDate: String?
    /// ブランド名。仕入れ内容画面の「ブランド」に出す。旧データはnil。
    var brand: String?
    /// 追加時点のオファー一覧スナップショット。出品フォームの初期価格(同コンディション最安landed)に使う。
    /// 追加時点で未取得ならnil。仕入れ内容を開いたときの価格の取り直し(設定・Amazon連携中のみ)が
    /// 保存されればその値に置き換わる。取り直さない場合は、仕入れフォームで価格を手動入力する。
    var offersResult: OffersResult?
    /// 出品済みフラグ(Phase 2)。putListingsItemがACCEPTEDで受理されたらtrueにする。
    var isListed: Bool
    /// 出品に使ったSKU(出品済みのときのみ)。
    var listedSku: String?
    /// 出品受理日時(出品済みのときのみ)。
    var listedAt: Date?
    /// SKU枝番(仕入れリストに追加した順に採番。追加日が変わったら1にリセット、削除しても詰めない)。
    /// 旧データ(採番導入前に追加された項目)はnilのまま残り、出品フォーム表示時に遅延採番する。
    var skuSequence: Int?
    /// 採番した日(yyyyMMdd)。skuSequenceとセットで永続化する(採番のやり直し防止用)。
    var skuSequenceDate: String?
    /// 出品コンディション(仕入れタブの一括変更・仕入れフォームの初期値に使う)。
    /// 旧データ(導入前に追加された項目)はnilのまま残る。未設定時の既定は`.usedGood`(良い)。
    var condition: ListingConditionType?
    /// 仕入れフォーム(PurchaseFormView)で保存した価格(円)。未保存(旧データ含む)はnil。
    /// 一括出品はこの値をそのまま使い、nilの商品は失敗リストへ回す(一括出品時に価格の再取得はしない)。
    var price: Int?
    /// 仕入れフォームで保存した数量。未保存(旧データ含む)はnil(一括出品時は1として扱う)。
    var quantity: Int?
    /// 仕入れフォームで保存したコンディション説明文。未保存(旧データ含む)はnil
    /// (一括出品時はコンディションに応じたテンプレートを都度適用する)。
    var conditionNote: String?
    /// 仕入れフォームで保存したSKU。未保存(旧データ含む)はnil(一括出品時は従来経路で生成する)。
    var sku: String?
    /// FBA出品するか。nil=設定タブのデフォルト値(purchaseUseFbaDefault)を採用する扱い
    /// (旧データもnilのため、設定変更時にまとめて追従する)。
    var useFba: Bool?
    /// FBA出品時の危険物規制の申告('none' | 'applicable' | 'unconfirmed')。旧データはnil=none扱い。
    var dgHazmat: String?
    /// Amazonの登録が「不明」と知ったうえで「該当しない」を選んだか。旧データはnil=未確認。
    var dgHazmatConfirmed: Bool?
    /// FBA出品時の電池の申告('none' | 'required')。旧データはnil=none扱い。
    var dgBatteries: String?
    /// 電池が付属・内蔵されるか。旧データはnil(dgBatteriesが"required"なら未確認の扱い)。
    var dgBatteriesIncluded: Bool?
    /// 付属する電池の材質。旧データはnil。
    var dgCellComposition: String?
    /// カタログに無い電池の項目の入力値。旧データはnil。
    var dgBatteryInput: BatteryInput?
    /// 仕入れ価格(円)。未保存(旧データ含む)はnil。利益セクションの入力値で、priceとは別枠
    /// (priceは出品価格)。
    var purchasePrice: Int?
    /// 発送費用(円)。自分が実際に払う発送コスト。未保存(旧データ含む)はnil
    /// (利益セクション表示時は設定の発送費用デフォルトを使う)。
    var shippingCost: Int?
    /// 配送料(円)。購入者が支払い自分に入金される額。未保存(旧データ含む)はnil
    /// (利益セクション表示時は設定の配送料デフォルトを使う)。
    var shippingIncome: Int?
    /// 仕入れ日。未保存(旧データ含む)はnil=addedAt(追加日)を仕入れ日として扱う。
    var purchaseDate: Date?
    /// 仕入先名(自由文字列。設定タブの仕入先リストから選ぶが、リストから削除されても保存値は残る)。
    var supplier: String?
    /// 自分用の内部メモ(出品には使わない)。
    var memo: String?
    /// Keepa経路の手数料情報(追加時に検索結果から引き継ぐ)。手数料概算に使う。
    /// 履歴や商品詳細経由の追加・旧データはnil(書籍想定の15.4%+140円で概算)。
    var feeInfo: FeeInfo?
    /// FBA手数料の目安(税込み・円)。追加時に検索応答の手数料表から引き継ぎ、実額を取れないときの概算に使う。
    /// 履歴からの追加・旧データはnil。
    var fbaFee: Int?
    /// Keepa経路の送料込み最安値。SP-APIのオファーが無いときの出品価格の自動入力に使う。
    var landedPrices: LandedPrices?
    /// Keepa経路の最安値(SearchPrices.new/used。日本では送料込み)。landedPricesも無いときの最後のフォールバック。
    var plainPrices: LandedPrices?
    /// 新品/中古の出品者数(追加時の値。価格の取り直しを保存すれば更新される)。Keepa経路ではオファー一覧が無いため、仕入れ内容の価格カードに使う。
    /// 旧データはnil。
    var sellerCounts: ProfitInputs.ConditionCounts?

    init(
        id: UUID = UUID(),
        addedAt: Date = Date(),
        asin: String,
        title: String?,
        imageUrl: String?,
        scannedCode: String?,
        isbn13: String?,
        salesRank: Int?,
        listPrice: Int? = nil,
        releaseDate: String? = nil,
        offersResult: OffersResult? = nil,
        isListed: Bool = false,
        listedSku: String? = nil,
        listedAt: Date? = nil,
        skuSequence: Int? = nil,
        skuSequenceDate: String? = nil,
        condition: ListingConditionType? = nil,
        price: Int? = nil,
        quantity: Int? = nil,
        conditionNote: String? = nil,
        sku: String? = nil,
        useFba: Bool? = nil,
        dgHazmat: String? = nil,
        dgHazmatConfirmed: Bool? = nil,
        dgBatteries: String? = nil,
        dgBatteriesIncluded: Bool? = nil,
        dgCellComposition: String? = nil,
        dgBatteryInput: BatteryInput? = nil,
        purchasePrice: Int? = nil,
        shippingCost: Int? = nil,
        shippingIncome: Int? = nil,
        purchaseDate: Date? = nil,
        supplier: String? = nil,
        memo: String? = nil,
        feeInfo: FeeInfo? = nil,
        landedPrices: LandedPrices? = nil,
        plainPrices: LandedPrices? = nil,
        sellerCounts: ProfitInputs.ConditionCounts? = nil,
        brand: String? = nil,
        fbaFee: Int? = nil
    ) {
        self.id = id
        self.addedAt = addedAt
        self.asin = asin
        self.title = title
        self.imageUrl = imageUrl
        self.scannedCode = scannedCode
        self.isbn13 = isbn13
        self.salesRank = salesRank
        self.listPrice = listPrice
        self.releaseDate = releaseDate
        self.offersResult = offersResult
        self.isListed = isListed
        self.listedSku = listedSku
        self.listedAt = listedAt
        self.skuSequence = skuSequence
        self.skuSequenceDate = skuSequenceDate
        self.condition = condition
        self.price = price
        self.quantity = quantity
        self.conditionNote = conditionNote
        self.sku = sku
        self.useFba = useFba
        self.dgHazmat = dgHazmat
        self.dgHazmatConfirmed = dgHazmatConfirmed
        self.dgBatteries = dgBatteries
        self.dgBatteriesIncluded = dgBatteriesIncluded
        self.dgCellComposition = dgCellComposition
        self.dgBatteryInput = dgBatteryInput
        self.purchasePrice = purchasePrice
        self.shippingCost = shippingCost
        self.shippingIncome = shippingIncome
        self.purchaseDate = purchaseDate
        self.supplier = supplier
        self.memo = memo
        self.feeInfo = feeInfo
        self.landedPrices = landedPrices
        self.plainPrices = plainPrices
        self.sellerCounts = sellerCounts
        self.brand = brand
        self.fbaFee = fbaFee
    }

    /// 仕入れ内容で使う価格一式(保存値)。
    var priceSnapshot: PriceSnapshot {
        PriceSnapshot(
            offers: offersResult,
            landedPrices: landedPrices,
            plainPrices: plainPrices,
            sellerCounts: sellerCounts
        )
    }

    /// 検索タブの最新結果カードから追加する場合のコンビニエンスinit。
    /// 保存済みの危険物・電池の申告(nil=旧データ→なし扱い)。
    var dangerousGoods: DangerousGoodsDeclaration {
        DangerousGoodsDeclaration(
            hazmat: dgHazmat,
            batteries: dgBatteries,
            batteriesIncluded: dgBatteriesIncluded,
            cellComposition: dgCellComposition,
            hazmatConfirmed: dgHazmatConfirmed ?? false
        )
    }

    init(result: SearchResult, scannedCode: String?, offersResult: OffersResult?) {
        self.init(
            asin: result.asin ?? "",
            title: result.title,
            imageUrl: result.imageUrl,
            scannedCode: scannedCode,
            isbn13: result.isbn13,
            salesRank: result.salesRank,
            // 定価はSearchResult直下ではなくProfitInputsの中にある(発売日は直下)。
            listPrice: result.profitInputs?.listPrice,
            releaseDate: result.releaseDate,
            offersResult: offersResult,
            feeInfo: result.feeInfo,
            landedPrices: result.landedPrices,
            plainPrices: result.prices.map { LandedPrices(new: $0.new, used: $0.used) },
            sellerCounts: result.profitInputs?.sellerCounts,
            brand: result.brand,
            fbaFee: result.profitInputs?.fbaFee
        )
    }
}
