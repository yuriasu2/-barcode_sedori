import Foundation
import Combine

/// 利益アラートの粗利・出品者数条件が参照する対象コンディション。
/// 条件ごとに別々のコンディションは持たず、この1つの共通設定を粗利・出品者数の両方が参照する(YAGNI)。
enum ProfitAlertCondition: String {
    case new
    case used
    /// 新品・中古のうち有利な方(高い方)で判定する(旧データ互換のため既存rawValueは変更しない)。
    case both
}

/// サーバーURLなどの設定値をUserDefaultsで永続化する。
final class SettingsStore: ObservableObject {
    static let shared = SettingsStore()

    private enum Keys {
        static let serverURL = "settings.serverURL"
        static let spapiLinkEnabled = "settings.spapiLinkEnabled"
        /// 旧: UserDefaultsに平文保存していたキー。現在はKeychainへ移行済み(初回起動時に自動移行して削除)。
        static let legacySpapiRefreshToken = "settings.spapiRefreshToken"
        /// 旧: UserDefaultsに平文保存していたselling_partner_id(公開の出品者ID)。
        /// 現在はKeychainへ移行済み(初回起動時に自動移行して削除)。
        ///
        /// 当初は「機密度が低いためUserDefaultsで十分」という判断だったが、リフレッシュトークンは
        /// Keychainに残る一方でこちらはアプリ再インストール時に消えてしまい、連携済みに見えるのに
        /// 出品者IDだけが空になるという不整合(出品制限・出品が黙って使えなくなるバグ)の原因になった。
        /// このため、機密度に関わらず永続性をリフレッシュトークンと揃えるためKeychainへ移した。
        static let legacySpapiSellerId = "settings.spapiSellerId"
        /// 旧: Amazon連携による7日間Proお試しに使っていたキー2種。
        /// お試し自体をApp Store審査(Guideline 5.6)対応で廃止したため、どちらも読み書きしない。
        /// 過去の端末に残っている値はそのまま放置してよい(このキー名は再利用しない)。
        /// 無料体験はStoreKitの導入オファーへ移行し、状態はStoreKitが持つ。
        static let legacySpapiTrialStartedAt = "settings.spapiTrialStartedAt"
        static let legacySpapiTrialExpiresAtCache = "settings.spapiTrialExpiresAtCache"

        /// 旧: UserDefaultsに平文保存していた利用者自身のKeepa APIキー(BYO)。
        /// 現在はKeychainへ移行済み(初回起動時に自動移行して削除)。
        static let legacyKeepaApiKey = "settings.keepaApiKey"

        // 利益アラート(Phase 1a)。既定は全条件OFFで既存ユーザーの挙動を変えない。
        static let profitAlertEnabled = "settings.profitAlert.enabled"
        static let profitAlertMarginEnabled = "settings.profitAlert.marginEnabled"
        static let profitAlertMarginThreshold = "settings.profitAlert.marginThreshold"
        static let profitAlertPurchaseCost = "settings.profitAlert.purchaseCost"
        static let profitAlertTargetCondition = "settings.profitAlert.targetCondition"
        static let profitAlertRankEnabled = "settings.profitAlert.rankEnabled"
        static let profitAlertRankThreshold = "settings.profitAlert.rankThreshold"
        static let profitAlertSellerCountEnabled = "settings.profitAlert.sellerCountEnabled"
        /// 新品用の出品者数閾値。旧キーをそのまま流用する(既存ユーザーの設定を引き継ぐため)。
        static let profitAlertSellerCountNewThreshold = "settings.profitAlert.sellerCountThreshold"
        static let profitAlertSellerCountUsedThreshold = "settings.profitAlert.sellerCountUsedThreshold"
        static let profitAlertListPriceEnabled = "settings.profitAlert.listPriceEnabled"
        static let profitAlertHapticsEnabled = "settings.profitAlert.hapticsEnabled"
        /// バーコード/OCR読み取り成功時の一瞬の振動(ScannerView)。利益アラートの振動とは別設定。
        static let scanSuccessHapticsEnabled = "settings.scanSuccessHapticsEnabled"
        /// スキャン時のメインカメラと超広角の自動切り替え(ScannerView)。
        static let autoLensSwitchingEnabled = "settings.autoLensSwitchingEnabled"

        // 出品(Phase 2): コンディション別説明文テンプレート。
        static let listingTemplateNew = "settings.listing.template.new"
        static let listingTemplateLikeNew = "settings.listing.template.likeNew"
        static let listingTemplateVeryGood = "settings.listing.template.veryGood"
        static let listingTemplateGood = "settings.listing.template.good"
        static let listingTemplateAcceptable = "settings.listing.template.acceptable"

        // 出品SKUフォーマット(部品列。JSONエンコードして保存)。
        static let listingSkuFormat = "settings.listing.skuFormat"

        /// SKU重複時の出品を防ぐか(一括出品時にSKU重複を検知して弾く)。既定true。
        static let preventDuplicateSku = "settings.preventDuplicateSku"

        // 仕入れフォーム(PurchaseFormView): 直近保存したコンディション(新規追加時の初期値に使う)。
        static let listingLastCondition = "settings.listing.lastCondition"

        // リンクボタン(検索タブの結果カード。2026-08 拡張)。
        /// 表示する4つのリンクボタン種別(順序も保持)。JSONエンコードして保存する。
        static let linkButtons = "settings.linkButtons"
        /// リンク検索を型番優先にするか。既定false(タイトル優先)。
        static let linkSearchByModelNumber = "settings.linkSearchByModelNumber"

        /// 検索タブの価格カードの粗利からFBA手数料も引くか。既定false。
        static let searchProfitSubtractsFba = "settings.searchProfitSubtractsFba"

        /// Keepaスロットルのデバッグ表示(開発者向け。DEBUGビルド専用)。既定false。
        static let keepaThrottleDebugEnabled = "settings.keepaThrottleDebugEnabled"
        /// Keepaスロットルのデモインスタンスを使うか(開発者向け。DEBUGビルド専用)。
        /// ONにするとリクエストにX-Keepa-Demoが付き、本番と隔離された'demo'インスタンスへ
        /// スロットル判定だけが振り分けられる(本番の共有Keepaキー利用者には影響しない)。既定false。
        static let keepaThrottleDemoEnabled = "settings.keepaThrottleDemoEnabled"

        // 仕入れ設定(PurchaseSettingsView): フォームのFBA・配送料デフォルトと仕入先リスト。
        static let purchaseUseFbaDefault = "purchase.useFbaDefault"
        /// 出品価格の自動入力で、最安値から配送料(purchaseShippingIncomeDefault)を引くか。既定OFF。
        static let purchaseSubtractShippingFromLowest = "purchase.subtractShippingFromLowest"
        /// 出品価格の自動入力で、コンディションの違いを見ず新品/中古の区分だけで最安値を選ぶか。既定OFF。
        static let purchaseIgnoresConditionGrade = "purchase.ignoresConditionGrade"
        /// 仕入れ内容を開いたときに最新の価格を取得するか。既定ON。
        static let purchaseRefreshesPricesOnOpen = "purchase.refreshesPricesOnOpen"
        /// 【旧】発送費用の単一値。プリセット化前のバージョンが書いた値で、初回起動時の移行にのみ読む
        /// (移行後は削除する)。キー名は導入時の「配送料」のまま流用していた。
        static let purchaseShippingCostDefault = "purchase.shippingDefault"
        /// 【旧】配送料の単一値。プリセット化前のバージョンが書いた値で、初回起動時の移行にのみ読む
        /// (移行後は削除する)。
        static let purchaseShippingIncomeDefault = "purchase.shippingIncomeDefault"
        /// 配送料の名前付きプリセット一覧。JSONエンコードして保存する。
        static let purchaseShippingIncomePresets = "purchase.shippingIncomePresets"
        /// 選択中の配送料プリセットのID(uuidString)。未選択なら削除する。
        static let purchaseShippingIncomeSelectedId = "purchase.shippingIncomeSelectedId"
        /// 発送費用の名前付きプリセット一覧。JSONエンコードして保存する。
        static let purchaseShippingCostPresets = "purchase.shippingCostPresets"
        /// 選択中の発送費用プリセットのID(uuidString)。未選択なら削除する。
        static let purchaseShippingCostSelectedId = "purchase.shippingCostSelectedId"
        static let purchaseSuppliers = "purchase.suppliers"
        static let purchaseLastSupplier = "purchase.lastSupplier"
        /// 仕入れフォームで最後に入力した仕入れ価格。未入力で保存したら削除する。
        static let purchaseLastPurchasePrice = "purchase.lastPurchasePrice"
    }

    /// Keychain上のアカウント名(リフレッシュトークン用)。
    private static let keychainRefreshTokenAccount = "spapi.refreshToken"

    /// Keychain上のアカウント名(Keepa APIキー用)。
    private static let keychainKeepaApiKeyAccount = "keepa.apiKey"

    /// Keychain上のアカウント名(SP-API出品者ID用)。
    private static let keychainSellerIdAccount = "spapi.sellerId"

    private let defaults: UserDefaults

    @Published var serverURLString: String {
        didSet {
            defaults.set(serverURLString, forKey: Keys.serverURL)
        }
    }

    /// SP-API連携(利用者自身のAmazon大口出品アカウントでの検索)を有効にするか
    @Published var spapiLinkEnabled: Bool {
        didSet {
            defaults.set(spapiLinkEnabled, forKey: Keys.spapiLinkEnabled)
        }
    }

    /// SP-API (LWA) リフレッシュトークン。
    /// 販売パートナーのセラーアカウントへのアクセス権を持つ機微情報のため、
    /// UserDefaults(平文)ではなくKeychainに保存する(AmazonのDPP要件)。
    @Published var spapiRefreshToken: String {
        didSet {
            KeychainStore.set(spapiRefreshToken, for: Self.keychainRefreshTokenAccount)
        }
    }

    /// SP-API出品者ID(selling_partner_id)。OAuth認可コールバックでAmazonから受け取る公開ID。
    /// Sellers APIからは取得不可能(応答にsellerId相当のフィールドが無い)なため、認可時に一度だけ
    /// 受け取ってここに保持し、出品系APIリクエストのヘッダー(X-Spapi-Seller-Id)で送る。
    ///
    /// リフレッシュトークンと同じくKeychainに保存する(理由はKeys.legacySpapiSellerId参照)。
    /// アプリ再インストール時もKeychainは残るため、トークンと出品者IDの永続性が揃う。
    @Published var spapiSellerId: String {
        didSet {
            KeychainStore.set(spapiSellerId, for: Self.keychainSellerIdAccount)
        }
    }

    /// 利用者自身のKeepa APIキー(BYO)。設定するとグラフ取得の消費先が自分の枠になり、
    /// SP-API連携済み時の連続スキャンでのグラフ取得待ち(GraphFetchPolicy)が不要になる。
    /// Pro限定(設定画面SettingsViewのKeepa連携セクション参照)。
    ///
    /// 有料Keepaアカウントの資格情報(漏れると他人にトークンを消費される)のため、
    /// SP-APIリフレッシュトークンと同じくUserDefaults(平文)ではなくKeychainに保存する。
    @Published var keepaApiKey: String {
        didSet {
            KeychainStore.set(keepaApiKey, for: Self.keychainKeepaApiKeyAccount)
        }
    }


    // リンクボタン(検索タブの結果カード。2026-08 拡張)。

    /// 結果カードに表示する4つのリンクボタン(順序も保持)。既定は仕入れ/Amazon/メルカリ/楽天市場。
    @Published var linkButtons: [LinkButtonKind] {
        didSet {
            guard let data = try? JSONEncoder().encode(linkButtons) else { return }
            defaults.set(data, forKey: Keys.linkButtons)
        }
    }

    /// リンク検索のキーワードを型番優先にするか。既定false(タイトル優先)。
    /// trueでも型番が無い商品(書籍など)は自動的にタイトルへフォールバックする。
    @Published var linkSearchByModelNumber: Bool {
        didSet {
            defaults.set(linkSearchByModelNumber, forKey: Keys.linkSearchByModelNumber)
        }
    }

    /// Keepaスロットルの内部状態(待ち時間・推定残量など)をアプリ上で確認するデバッグ表示。
    /// 開発者向けでDEBUGビルドのみ意味を持つ(トグル自体もDEBUG専用UI)。既定false。
    @Published var keepaThrottleDebugEnabled: Bool {
        didSet {
            defaults.set(keepaThrottleDebugEnabled, forKey: Keys.keepaThrottleDebugEnabled)
        }
    }

    /// Keepaスロットルのデモインスタンス('demo')を使うか。ONにするとリクエストへ
    /// X-Keepa-Demoヘッダーが付与され、本番の共有インスタンス('global')とは完全に
    /// 隔離された状態でスロットルの挙動(ブレーキ・キュー・お断り)を再現できる。既定false。
    @Published var keepaThrottleDemoEnabled: Bool {
        didSet {
            defaults.set(keepaThrottleDemoEnabled, forKey: Keys.keepaThrottleDemoEnabled)
        }
    }

    /// リンクボタンの既定表示4つ(仕入れ/Amazon/メルカリ/楽天市場)。
    static let defaultLinkButtons: [LinkButtonKind] = [.purchase, .amazon, .mercari, .rakuten]

    // 利益アラート(Phase 1a)。既定は全てOFF。

    /// 利益アラート機能全体のマスタースイッチ。既定はOFF(未使用者に影響を与えない)。
    @Published var profitAlertEnabled: Bool {
        didSet {
            defaults.set(profitAlertEnabled, forKey: Keys.profitAlertEnabled)
        }
    }

    /// 粗利条件(breakEven − 仕入れ値 ≥ 閾値)を有効にするか
    @Published var profitAlertMarginEnabled: Bool {
        didSet {
            defaults.set(profitAlertMarginEnabled, forKey: Keys.profitAlertMarginEnabled)
        }
    }

    /// 粗利条件の閾値(円)
    @Published var profitAlertMarginThreshold: Int {
        didSet {
            defaults.set(profitAlertMarginThreshold, forKey: Keys.profitAlertMarginThreshold)
        }
    }

    /// 粗利計算に使う仕入れ値(円)
    @Published var profitAlertPurchaseCost: Int {
        didSet {
            defaults.set(profitAlertPurchaseCost, forKey: Keys.profitAlertPurchaseCost)
        }
    }

    /// 粗利・出品者数条件が参照する対象コンディション(新品/中古の共通設定)
    @Published var profitAlertTargetCondition: ProfitAlertCondition {
        didSet {
            defaults.set(profitAlertTargetCondition.rawValue, forKey: Keys.profitAlertTargetCondition)
        }
    }

    /// ランキング条件(salesRank ≤ 閾値)を有効にするか
    @Published var profitAlertRankEnabled: Bool {
        didSet {
            defaults.set(profitAlertRankEnabled, forKey: Keys.profitAlertRankEnabled)
        }
    }

    /// ランキング条件の閾値
    @Published var profitAlertRankThreshold: Int {
        didSet {
            defaults.set(profitAlertRankThreshold, forKey: Keys.profitAlertRankThreshold)
        }
    }

    /// 出品者数条件(sellerCounts[対象コンディション] ≤ 閾値)を有効にするか
    @Published var profitAlertSellerCountEnabled: Bool {
        didSet {
            defaults.set(profitAlertSellerCountEnabled, forKey: Keys.profitAlertSellerCountEnabled)
        }
    }

    /// 出品者数条件の閾値・新品(人)
    @Published var profitAlertSellerCountNewThreshold: Int {
        didSet {
            defaults.set(profitAlertSellerCountNewThreshold, forKey: Keys.profitAlertSellerCountNewThreshold)
        }
    }

    /// 出品者数条件の閾値・中古(人)
    @Published var profitAlertSellerCountUsedThreshold: Int {
        didSet {
            defaults.set(profitAlertSellerCountUsedThreshold, forKey: Keys.profitAlertSellerCountUsedThreshold)
        }
    }

    /// 売値≥定価条件を有効にするか
    @Published var profitAlertListPriceEnabled: Bool {
        didSet {
            defaults.set(profitAlertListPriceEnabled, forKey: Keys.profitAlertListPriceEnabled)
        }
    }

    /// 利益アラート発火時にバイブレーションを鳴らすか。既定はtrue(現状の挙動=常に振動、を変えない)。
    @Published var profitAlertHapticsEnabled: Bool {
        didSet {
            defaults.set(profitAlertHapticsEnabled, forKey: Keys.profitAlertHapticsEnabled)
        }
    }

    /// バーコード/OCR読み取り成功時の一瞬の振動(ScannerView.emit)を鳴らすか。
    /// 利益アラートの振動(profitAlertHapticsEnabled)とは別物。既定はtrue(現状の挙動を変えない)。
    /// ScannerViewはUIKit側のクラスでSettingsStoreを注入されていないため、
    /// SettingsStore.shared.scanSuccessHapticsEnabledを直接参照する(シングルトンなので安全)。
    @Published var scanSuccessHapticsEnabled: Bool {
        didSet {
            defaults.set(scanSuccessHapticsEnabled, forKey: Keys.scanSuccessHapticsEnabled)
        }
    }

    /// スキャン時にメインカメラ(広角)と超広角を自動で切り替えるか。既定はfalse
    /// (対応機種の1倍は超広角+2倍相当。ピンチで拡大中は設定によらずiOSが選ぶ)。対応機種かどうかは ScannerCameraSupport で判定する(非対応機種の1倍は広角)。
    @Published var autoLensSwitchingEnabled: Bool {
        didSet {
            defaults.set(autoLensSwitchingEnabled, forKey: Keys.autoLensSwitchingEnabled)
        }
    }

    // 出品(Phase 2): コンディション別説明文テンプレート。

    /// 出品説明文テンプレート(新品)
    @Published var listingTemplateNew: String {
        didSet {
            defaults.set(listingTemplateNew, forKey: Keys.listingTemplateNew)
        }
    }

    /// 出品説明文テンプレート(ほぼ新品)
    @Published var listingTemplateLikeNew: String {
        didSet {
            defaults.set(listingTemplateLikeNew, forKey: Keys.listingTemplateLikeNew)
        }
    }

    /// 出品説明文テンプレート(非常に良い)
    @Published var listingTemplateVeryGood: String {
        didSet {
            defaults.set(listingTemplateVeryGood, forKey: Keys.listingTemplateVeryGood)
        }
    }

    /// 出品説明文テンプレート(良い)
    @Published var listingTemplateGood: String {
        didSet {
            defaults.set(listingTemplateGood, forKey: Keys.listingTemplateGood)
        }
    }

    /// 出品説明文テンプレート(可)
    @Published var listingTemplateAcceptable: String {
        didSet {
            defaults.set(listingTemplateAcceptable, forKey: Keys.listingTemplateAcceptable)
        }
    }

    /// 出品SKUフォーマット(部品列)。並べ替え画面(SkuFormatSettingsView)で編集する。
    /// JSONエンコードしてUserDefaultsに保存し、読めない/未設定時は既定フォーマットに戻す。
    @Published var listingSkuFormat: [SkuComponent] {
        didSet {
            guard let data = try? JSONEncoder().encode(listingSkuFormat) else { return }
            defaults.set(data, forKey: Keys.listingSkuFormat)
        }
    }

    /// 既定のSKUフォーマット。従来の `AMLZ-YYYYMMDD-連番` と同じ見た目になる並び
    /// (枝番は自動付与ではなく部品として含めている)。
    static let defaultListingSkuFormat: [SkuComponent] = [.text("AMLZ-"), .year4, .month, .day, .sequence]

    /// SKU重複時の出品を防ぐか。既定true(オフにすると重複時に既存出品が上書きされる)。
    @Published var preventDuplicateSku: Bool {
        didSet {
            defaults.set(preventDuplicateSku, forKey: Keys.preventDuplicateSku)
        }
    }

    /// 仕入れフォームで直近保存したコンディション(新規追加時の初期値に使う)。
    /// 一度も保存していなければnil(この場合フォーム側が`.usedVeryGood`を既定値として使う)。
    @Published var lastListingCondition: ListingConditionType? {
        didSet {
            if let lastListingCondition {
                defaults.set(lastListingCondition.rawValue, forKey: Keys.listingLastCondition)
            } else {
                defaults.removeObject(forKey: Keys.listingLastCondition)
            }
        }
    }

    // 仕入れ設定(PurchaseSettingsView)。

    /// 検索タブの価格カードの粗利からFBA手数料も引くか。既定OFF。
    /// 出品の「FBAを利用」(purchaseUseFbaDefault)とは連動しない。
    @Published var searchProfitSubtractsFba: Bool {
        didSet {
            defaults.set(searchProfitSubtractsFba, forKey: Keys.searchProfitSubtractsFba)
        }
    }

    /// 仕入れフォームのFBA利用トグルの既定値。商品ごとに変更できる(PurchaseListItem.useFba)。既定OFF。
    @Published var purchaseUseFbaDefault: Bool {
        didSet {
            defaults.set(purchaseUseFbaDefault, forKey: Keys.purchaseUseFbaDefault)
        }
    }

    /// 出品価格の自動入力で、最安値から配送料を引くか。既定OFF(既存ユーザーの挙動を変えないため)。
    /// 引く額は purchaseShippingIncomeDefault。FBA利用時は配送料収入が無いため引かない
    /// (判定はListingModels.autoFillListingPriceの呼び出し側で配送料0を渡すことで表現する)。
    @Published var purchaseSubtractShippingFromLowest: Bool {
        didSet {
            defaults.set(purchaseSubtractShippingFromLowest, forKey: Keys.purchaseSubtractShippingFromLowest)
        }
    }

    /// 出品価格の自動入力で、コンディションを問わず最安値を使うか。
    /// 既定OFF(同じコンディションの最安値を優先する)。
    @Published var purchaseIgnoresConditionGrade: Bool {
        didSet {
            defaults.set(purchaseIgnoresConditionGrade, forKey: Keys.purchaseIgnoresConditionGrade)
        }
    }

    /// 仕入れ内容を開いたとき、最新の価格を取得するか(Amazon連携中のみ動く)。既定ON。
    @Published var purchaseRefreshesPricesOnOpen: Bool {
        didSet {
            defaults.set(purchaseRefreshesPricesOnOpen, forKey: Keys.purchaseRefreshesPricesOnOpen)
        }
    }

    /// 配送料(購入者が支払い自分に入金される額)の名前付きプリセット一覧(追加順)。
    @Published var purchaseShippingIncomePresets: [ShippingPreset] {
        didSet {
            guard let data = try? JSONEncoder().encode(purchaseShippingIncomePresets) else { return }
            defaults.set(data, forKey: Keys.purchaseShippingIncomePresets)
        }
    }

    /// 選択中の配送料プリセットのID。未選択(または選択中を削除した直後)はnil。
    @Published var purchaseShippingIncomeSelectedId: UUID? {
        didSet {
            if let purchaseShippingIncomeSelectedId {
                defaults.set(purchaseShippingIncomeSelectedId.uuidString, forKey: Keys.purchaseShippingIncomeSelectedId)
            } else {
                defaults.removeObject(forKey: Keys.purchaseShippingIncomeSelectedId)
            }
        }
    }

    /// 発送費用(自分が払う発送コスト)の名前付きプリセット一覧(追加順)。
    @Published var purchaseShippingCostPresets: [ShippingPreset] {
        didSet {
            guard let data = try? JSONEncoder().encode(purchaseShippingCostPresets) else { return }
            defaults.set(data, forKey: Keys.purchaseShippingCostPresets)
        }
    }

    /// 選択中の発送費用プリセットのID。未選択(または選択中を削除した直後)はnil。
    @Published var purchaseShippingCostSelectedId: UUID? {
        didSet {
            if let purchaseShippingCostSelectedId {
                defaults.set(purchaseShippingCostSelectedId.uuidString, forKey: Keys.purchaseShippingCostSelectedId)
            } else {
                defaults.removeObject(forKey: Keys.purchaseShippingCostSelectedId)
            }
        }
    }

    /// 仕入れフォームの配送料(円)の初期値。選択中プリセットの金額。未選択なら0円。
    /// 呼び出し側(PurchaseFormView)の契約を変えないため、プリセット化後も名前と型を保っている。
    var purchaseShippingIncomeDefault: Int {
        Self.selectedAmount(in: purchaseShippingIncomePresets, id: purchaseShippingIncomeSelectedId)
    }

    /// 仕入れフォームの発送費用(円)の初期値。選択中プリセットの金額。未選択なら0円。
    var purchaseShippingCostDefault: Int {
        Self.selectedAmount(in: purchaseShippingCostPresets, id: purchaseShippingCostSelectedId)
    }

    /// 選択中プリセットの金額を解決する。配送料・発送費用で同じ規則のため共通化する。
    /// 未選択(IDがnil)・選択中が削除済み(IDに対応するプリセットが無い)ときは0を返す。
    private static func selectedAmount(in presets: [ShippingPreset], id: UUID?) -> Int {
        guard let id, let preset = presets.first(where: { $0.id == id }) else { return 0 }
        return preset.amount
    }

    /// 送料プリセットを読み込む。プリセットがまだ無く、旧バージョンの単一値が残っていれば、
    /// そのときだけプリセット1件へ移行して選択状態にする(既存ユーザーの設定を失わないため)。
    ///
    /// init内から呼ぶためstatic。init内でのプロパティ代入はdidSetを発火させないので、
    /// 移行結果の永続化はこの中で明示的に行う。
    /// - Returns: (プリセット一覧, 選択中ID)
    private static func loadShippingPresets(
        defaults: UserDefaults,
        presetsKey: String,
        selectedIdKey: String,
        legacyAmountKey: String
    ) -> ([ShippingPreset], UUID?) {
        var presets: [ShippingPreset] = []
        if let data = defaults.data(forKey: presetsKey),
           let decoded = try? JSONDecoder().decode([ShippingPreset].self, from: data) {
            presets = decoded
        }
        let selectedId = defaults.string(forKey: selectedIdKey).flatMap(UUID.init(uuidString:))

        // 既にプリセットがあれば移行済み。旧値が未設定/0円なら移行するものが無い。
        guard presets.isEmpty,
              let legacyAmount = defaults.object(forKey: legacyAmountKey) as? Int,
              legacyAmount > 0 else {
            return (presets, selectedId)
        }

        let migrated = ShippingPreset(id: UUID(), name: "デフォルト", amount: legacyAmount)
        guard let data = try? JSONEncoder().encode([migrated]) else {
            return (presets, selectedId)
        }
        defaults.set(data, forKey: presetsKey)
        defaults.set(migrated.id.uuidString, forKey: selectedIdKey)
        // 次回起動で二重に取り込まないよう旧キーを消す。
        defaults.removeObject(forKey: legacyAmountKey)
        return ([migrated], migrated.id)
    }

    /// 登録済み仕入先リスト(追加順)。仕入れフォームの仕入先Pickerの選択肢に使う。
    @Published var purchaseSuppliers: [String] {
        didSet {
            defaults.set(purchaseSuppliers, forKey: Keys.purchaseSuppliers)
        }
    }

    /// 仕入れフォームで最後に選んだ仕入先(新規追加時の初期値に使う。lastListingConditionと同方式)。
    /// 一度も選んでいなければnil(この場合フォーム側は「未選択」を既定値として使う)。
    @Published var purchaseLastSupplier: String? {
        didSet {
            if let purchaseLastSupplier {
                defaults.set(purchaseLastSupplier, forKey: Keys.purchaseLastSupplier)
            } else {
                defaults.removeObject(forKey: Keys.purchaseLastSupplier)
            }
        }
    }

    /// 仕入れフォームで最後に入力した仕入れ価格(新規追加時の初期値に使う。purchaseLastSupplierと同方式)。
    /// 同じ店で同じ値段の物を続けて登録することが多いため、前回の値から始められるようにする。
    /// 一度も入力していなければnil(この場合フォーム側は未入力で始まる)。
    @Published var purchaseLastPurchasePrice: Int? {
        didSet {
            if let purchaseLastPurchasePrice {
                defaults.set(purchaseLastPurchasePrice, forKey: Keys.purchaseLastPurchasePrice)
            } else {
                defaults.removeObject(forKey: Keys.purchaseLastPurchasePrice)
            }
        }
    }

    // 出品説明文テンプレートの既定値(設定画面・出品フォームで編集可)。
    static let defaultListingTemplateNew =
        "新品・未使用品です。丁寧に梱包してお届けします。"
    static let defaultListingTemplateLikeNew =
        "使用感がほとんど無い美品です。目立った傷・汚れはありません。丁寧に梱包してお届けします。"
    static let defaultListingTemplateVeryGood =
        "使用感は少なく良好な状態です。目立つ傷・汚れはありません。丁寧に梱包してお届けします。"
    static let defaultListingTemplateGood =
        "通常の使用感がありますが、問題なくお使いいただけます。検品のうえ丁寧に梱包してお届けします。"
    static let defaultListingTemplateAcceptable =
        "使用感・傷みがありますが、使用には支障ありません。状態をご了承のうえご購入ください。"

    /// 本番APIの既定URL(独自ドメイン)。
    /// Cloudflare Workers を指すが、DNSで切替可能なため将来サーバーを移してもアプリ更新は不要。
    static let defaultServerURL = "https://api.sellira.jp"

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults
        #if DEBUG
        self.serverURLString = defaults.string(forKey: Keys.serverURL) ?? Self.defaultServerURL
        #else
        self.serverURLString = Self.defaultServerURL
        #endif
        self.spapiLinkEnabled = defaults.bool(forKey: Keys.spapiLinkEnabled)
        // 出品者IDはKeychainから読む(移行処理はリフレッシュトークンと合わせて後段でまとめて行う)。
        self.spapiSellerId = ""
        // リンクボタン。未設定/デコード失敗時は既定4つ(仕入れ/Amazon/メルカリ/楽天市場)で読み込む。
        if let data = defaults.data(forKey: Keys.linkButtons),
           let decoded = try? JSONDecoder().decode([LinkButtonKind].self, from: data) {
            self.linkButtons = decoded
        } else {
            self.linkButtons = Self.defaultLinkButtons
        }
        self.linkSearchByModelNumber = defaults.bool(forKey: Keys.linkSearchByModelNumber)
        self.keepaThrottleDebugEnabled = defaults.bool(forKey: Keys.keepaThrottleDebugEnabled)
        self.keepaThrottleDemoEnabled = defaults.bool(forKey: Keys.keepaThrottleDemoEnabled)

        // 利益アラート(Phase 1a)。未設定時は全条件OFF・既定値で読み込む(既存ユーザーの挙動は不変)。
        self.profitAlertEnabled = defaults.bool(forKey: Keys.profitAlertEnabled)
        self.profitAlertMarginEnabled = defaults.bool(forKey: Keys.profitAlertMarginEnabled)
        self.profitAlertMarginThreshold = (defaults.object(forKey: Keys.profitAlertMarginThreshold) as? Int) ?? 300
        self.profitAlertPurchaseCost = (defaults.object(forKey: Keys.profitAlertPurchaseCost) as? Int) ?? 0
        self.profitAlertTargetCondition = ProfitAlertCondition(
            rawValue: defaults.string(forKey: Keys.profitAlertTargetCondition) ?? ""
        ) ?? .both
        self.profitAlertRankEnabled = defaults.bool(forKey: Keys.profitAlertRankEnabled)
        self.profitAlertRankThreshold = (defaults.object(forKey: Keys.profitAlertRankThreshold) as? Int) ?? 100_000
        self.profitAlertSellerCountEnabled = defaults.bool(forKey: Keys.profitAlertSellerCountEnabled)
        self.profitAlertSellerCountNewThreshold = (defaults.object(forKey: Keys.profitAlertSellerCountNewThreshold) as? Int) ?? 10
        self.profitAlertSellerCountUsedThreshold = (defaults.object(forKey: Keys.profitAlertSellerCountUsedThreshold) as? Int) ?? 10
        self.profitAlertListPriceEnabled = defaults.bool(forKey: Keys.profitAlertListPriceEnabled)
        self.profitAlertHapticsEnabled = (defaults.object(forKey: Keys.profitAlertHapticsEnabled) as? Bool) ?? true
        self.scanSuccessHapticsEnabled = (defaults.object(forKey: Keys.scanSuccessHapticsEnabled) as? Bool) ?? true
        self.autoLensSwitchingEnabled = (defaults.object(forKey: Keys.autoLensSwitchingEnabled) as? Bool) ?? false

        // 出品説明文テンプレート(Phase 2)。未設定時は既定文で読み込む。
        self.listingTemplateNew =
            defaults.string(forKey: Keys.listingTemplateNew) ?? Self.defaultListingTemplateNew
        self.listingTemplateLikeNew =
            defaults.string(forKey: Keys.listingTemplateLikeNew) ?? Self.defaultListingTemplateLikeNew
        self.listingTemplateVeryGood =
            defaults.string(forKey: Keys.listingTemplateVeryGood) ?? Self.defaultListingTemplateVeryGood
        self.listingTemplateGood =
            defaults.string(forKey: Keys.listingTemplateGood) ?? Self.defaultListingTemplateGood
        self.listingTemplateAcceptable =
            defaults.string(forKey: Keys.listingTemplateAcceptable) ?? Self.defaultListingTemplateAcceptable

        // 出品SKUフォーマット。未設定/デコード失敗時は既定フォーマット(従来と同じ見た目)で読み込む。
        if let data = defaults.data(forKey: Keys.listingSkuFormat),
           let decoded = try? JSONDecoder().decode([SkuComponent].self, from: data) {
            self.listingSkuFormat = decoded
        } else {
            self.listingSkuFormat = Self.defaultListingSkuFormat
        }

        // SKU重複時の出品を防ぐか。未設定時は既定true(重複防止を有効にしておく)。
        self.preventDuplicateSku = (defaults.object(forKey: Keys.preventDuplicateSku) as? Bool) ?? true

        // 仕入れフォームの直近コンディション。未設定(一度も保存していない)ならnilのまま。
        self.lastListingCondition = defaults.string(forKey: Keys.listingLastCondition)
            .flatMap(ListingConditionType.init(rawValue:))

        // 仕入れ設定(PurchaseSettingsView)。未設定時は既定値(FBA OFF・配送料/発送費用0円・仕入先リスト空)で読み込む。
        self.searchProfitSubtractsFba = defaults.bool(forKey: Keys.searchProfitSubtractsFba)
        self.purchaseUseFbaDefault = defaults.bool(forKey: Keys.purchaseUseFbaDefault)
        self.purchaseSubtractShippingFromLowest = defaults.bool(forKey: Keys.purchaseSubtractShippingFromLowest)
        self.purchaseIgnoresConditionGrade = defaults.bool(forKey: Keys.purchaseIgnoresConditionGrade)
        self.purchaseRefreshesPricesOnOpen = (defaults.object(forKey: Keys.purchaseRefreshesPricesOnOpen) as? Bool) ?? true
        // 送料プリセット。旧バージョンの単一値が残っていれば初回だけ1件へ移行する(loadShippingPresets参照)。
        let (costPresets, costSelectedId) = Self.loadShippingPresets(
            defaults: defaults,
            presetsKey: Keys.purchaseShippingCostPresets,
            selectedIdKey: Keys.purchaseShippingCostSelectedId,
            legacyAmountKey: Keys.purchaseShippingCostDefault
        )
        self.purchaseShippingCostPresets = costPresets
        self.purchaseShippingCostSelectedId = costSelectedId

        let (incomePresets, incomeSelectedId) = Self.loadShippingPresets(
            defaults: defaults,
            presetsKey: Keys.purchaseShippingIncomePresets,
            selectedIdKey: Keys.purchaseShippingIncomeSelectedId,
            legacyAmountKey: Keys.purchaseShippingIncomeDefault
        )
        self.purchaseShippingIncomePresets = incomePresets
        self.purchaseShippingIncomeSelectedId = incomeSelectedId
        self.purchaseSuppliers = defaults.stringArray(forKey: Keys.purchaseSuppliers) ?? []
        self.purchaseLastSupplier = defaults.string(forKey: Keys.purchaseLastSupplier)
        // integer(forKey:)は未保存でも0を返し「0円を入力した」と区別が付かないためobjectで読む。
        self.purchaseLastPurchasePrice = defaults.object(forKey: Keys.purchaseLastPurchasePrice) as? Int

        // リフレッシュトークンはKeychainから読む。
        // 旧バージョンでUserDefaultsに平文保存されていた場合は、ここでKeychainへ移行し平文を削除する。
        if let keychainToken = KeychainStore.get(Self.keychainRefreshTokenAccount) {
            self.spapiRefreshToken = keychainToken
        } else if let legacyToken = defaults.string(forKey: Keys.legacySpapiRefreshToken),
                  !legacyToken.isEmpty {
            self.spapiRefreshToken = legacyToken
            KeychainStore.set(legacyToken, for: Self.keychainRefreshTokenAccount)
            defaults.removeObject(forKey: Keys.legacySpapiRefreshToken)
        } else {
            self.spapiRefreshToken = ""
            // 空文字のまま残っている旧キーも掃除しておく。
            defaults.removeObject(forKey: Keys.legacySpapiRefreshToken)
        }

        // 出品者IDもリフレッシュトークンと同じ作法でKeychainから読む。
        // 旧バージョンでUserDefaultsに平文保存されていた場合は、ここでKeychainへ移行し削除する。
        if let keychainSellerId = KeychainStore.get(Self.keychainSellerIdAccount) {
            self.spapiSellerId = keychainSellerId
        } else if let legacySellerId = defaults.string(forKey: Keys.legacySpapiSellerId),
                  !legacySellerId.isEmpty {
            self.spapiSellerId = legacySellerId
            KeychainStore.set(legacySellerId, for: Self.keychainSellerIdAccount)
            defaults.removeObject(forKey: Keys.legacySpapiSellerId)
        } else {
            self.spapiSellerId = ""
            // 空文字のまま残っている旧キーも掃除しておく。
            defaults.removeObject(forKey: Keys.legacySpapiSellerId)
        }

        // Keepa APIキーも同じ作法でKeychainから読む。
        // 2026-08の初期実装ではUserDefaultsに平文保存していたため、その値をKeychainへ移行して平文を削除する。
        if let keychainKeepaKey = KeychainStore.get(Self.keychainKeepaApiKeyAccount) {
            self.keepaApiKey = keychainKeepaKey
        } else if let legacyKeepaKey = defaults.string(forKey: Keys.legacyKeepaApiKey),
                  !legacyKeepaKey.isEmpty {
            self.keepaApiKey = legacyKeepaKey
            KeychainStore.set(legacyKeepaKey, for: Self.keychainKeepaApiKeyAccount)
            defaults.removeObject(forKey: Keys.legacyKeepaApiKey)
        } else {
            self.keepaApiKey = ""
            defaults.removeObject(forKey: Keys.legacyKeepaApiKey)
        }

        // 「自分のSP-APIを使用する」トグルを画面から廃止したことに伴う移行措置。
        // 旧トグルをOFFのまま(=spapiLinkEnabled=false)でもリフレッシュトークンだけは
        // 既に持っている利用者がいる場合、新画面にはONにする手段が無いため連携済み扱いに
        // ならず詰んでしまう。トークンが非空ならここで有効化して救済する。
        //
        // 注意: この処理は「旧トグルOFFのまま」以外に、アプリ再インストール時にも発動する。
        // Keychain(リフレッシュトークン)は再インストール後も残るがUserDefaults
        // (spapiLinkEnabled)は消えるため、ここでtrueに戻ってしまう。出品者ID(spapiSellerId)を
        // Keychainへ移す前はこれが「連携済みと表示されるのに出品者IDが空で出品が黙って
        // 使えなくなる」バグの一因だった(現在はneedsSpApiRelinkで不整合を検出して案内する)。
        if !self.spapiLinkEnabled && !self.spapiRefreshToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty {
            self.spapiLinkEnabled = true
        }

    }

    /// SP-API連携が利用可能か(有効かつリフレッシュトークンが非空)
    var isSpApiLinkUsable: Bool {
        spapiLinkEnabled
            && !spapiRefreshToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// 利用者自身のKeepa APIキーが設定済みか(非空)。Pro限定機能のためisPro判定は
    /// 呼び出し側(APIClient/PriceHistoryChartView/SettingsView)で行う。
    var isKeepaKeyUsable: Bool {
        !keepaApiKey.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// 出品導線を表示してよいか(SP-API連携が利用可能、かつsellerIdも取得済み)。
    /// sellerIdはOAuth再認可時のコールバックでのみ取得できるため、旧認可のまま
    /// (連携済みだがsellerId未取得)のユーザーはfalseとなり出品導線を出さない。
    var isListingReady: Bool {
        isSpApiLinkUsable
            && !spapiSellerId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// リフレッシュトークンはあるのに出品者IDが空という不整合状態か。
    /// 再インストール時にKeychain(トークン)だけが残りUserDefaults(出品者ID)が消えると発生した。
    /// 出品者IDはOAuth再認可時にしか取得できないため、この状態は再連携でしか解消できない。
    /// 連携済みと見せかけたまま出品制限・出品が黙って使えなくなるのを防ぐため、明示的に検出する。
    var needsSpApiRelink: Bool {
        !spapiRefreshToken.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
            && spapiSellerId.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
    }

    /// 出品フォームがコンディション選択に応じて自動適用するテンプレート本文を返す。
    func listingTemplate(for condition: ListingConditionType) -> String {
        switch condition {
        case .newNew: return listingTemplateNew
        case .usedLikeNew: return listingTemplateLikeNew
        case .usedVeryGood: return listingTemplateVeryGood
        case .usedGood: return listingTemplateGood
        case .usedAcceptable: return listingTemplateAcceptable
        }
    }

    /// 仕入れリスト項目の出品SKUを組み立てる。年月日は「枝番を採番した日」を使う。
    /// 枝番(skuSequence)はPurchaseListStoreが採番時にskuSequenceDateへ採番日を記録しており、
    /// 日付部分もそれに合わせないと、通常追加(追加日基準)と遅延採番(採番日基準)で枝番の
    /// 基準日がズレたときに、日付+枝番の組み合わせが別の項目と衝突して同一SKUが二重発行され、
    /// Amazon側で既存出品を上書きしてしまう事故になるため。
    /// skuSequenceDateが無い/不正(旧データ、採番前呼び出し等)な場合はitem.addedAtにフォールバックする。
    /// 枝番が未採番(skuSequenceがnil)の場合は呼び出し側(PurchaseFormViewModel等)が
    /// PurchaseListStore.assignSkuSequenceIfNeededで先に採番してから呼ぶこと。
    func listingSku(for item: PurchaseListItem) -> String {
        let skuDate = item.skuSequenceDate.flatMap { SkuGenerator.date(fromDateString: $0) } ?? item.addedAt
        return SkuGenerator.build(
            components: listingSkuFormat,
            addedDate: skuDate,
            asin: item.asin,
            jan: item.scannedCode,
            sequence: item.skuSequence ?? 1,
            quantity: item.quantity ?? 1
        )
    }
}
