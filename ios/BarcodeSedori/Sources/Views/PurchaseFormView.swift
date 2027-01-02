import SwiftUI
import UIKit

/// 仕入れフォーム(仕入れフロー再設計)。出品フォーム(旧ListingFormView)と同じ項目構成
/// (コンディション/価格/数量/SKU/説明文)を持つが、「出品する」ボタンは無く、保存(緑チェック)で
/// 仕入れリストへの登録・上書きのみを行う。出品制限チェックは行わない(一括出品時に従来通り行う)。
enum PurchaseFormMode {
    /// 新規追加: まだ仕入れリストへ登録していない下書き。保存で初めてPurchaseListStoreへ追加される。
    case add(draft: PurchaseListItem)
    /// 編集: 仕入れリストに既にある項目。保存で上書きする。
    case edit(item: PurchaseListItem)
}

@MainActor
final class PurchaseFormViewModel: ObservableObject {
    /// 出品制限チェックの状態(仕入れフォームでは表示のみ。保存はブロックしない)。
    /// SP-API未連携/Pro未加入では`.unavailable`のままチェック自体を行わず、セクションも表示しない
    /// (Keepa経路ユーザーのフォームを汚さないため)。
    enum RestrictionState: Equatable {
        case unavailable
        case checking
        case allowed
        case restricted(message: String?, approvalUrl: String?)
        case failed(String)
    }

    @Published var condition: ListingConditionType {
        didSet {
            // コンディション変更でテンプレートを再適用する(旧ListingFormViewと同じ挙動)。
            conditionNote = settings.listingTemplate(for: condition)
            // 価格の自動提案(同じコンディションの最安値を優先)は新規追加時のみ再計算する。
            // 編集時にコンディションを変えても、既に保存されている(またはユーザーが入力した)価格は保持する。
            if case .add = mode {
                let autoPrice = autoFilledPrice()
                price = autoPrice
                lastAutoFilledPrice = autoPrice
            }
            regenerateSkuIfNotEdited()
            // コンディションが変われば制限判定も変わり得るため再チェックする。
            startRestrictionCheck()
        }
    }
    @Published private(set) var restrictionState: RestrictionState = .unavailable

    @Published var price: Int? {
        didSet {
            // 出品価格が変わるたびに手数料を取り直す(0.5秒デバウンス。連打で無駄打ちしない)。
            scheduleFeesFetch()
        }
    }
    /// 配送料(円)。購入者が支払い自分に入金される額。販売手数料の計算基礎(出品価格+配送料)に
    /// 使うため、変更のたびに出品価格と同じデバウンスで手数料を取り直す。初期値は設定の
    /// 配送料デフォルト(新規)/保存値(編集)。
    @Published var shippingIncome: Int? {
        didSet {
            scheduleFeesFetch()
        }
    }
    @Published var quantity: Int {
        didSet {
            regenerateSkuIfNotEdited()
        }
    }
    @Published var sku: String
    @Published var conditionNote: String

    /// FBAを利用して出品するか。トグル切替のたびに手数料を取り直す(FBA手数料の有無が変わるため)。
    /// FBAはAmazonが配送するため出品者に配送料収入が無く、購入者への発送費用も発生しない
    /// (FBA倉庫への納品送料がある場合は発送費用に手入力してもらう)。そのためONで配送料・発送費用を
    /// 自動的に0にし、OFFに戻したら設定の各デフォルトへ戻す(手入力での上書きは引き続き可能)。
    @Published var useFba: Bool {
        didSet {
            guard useFba != oldValue else { return }
            // 編集時は配送料・発送費用のテキスト欄が無くなっているため、OFFに戻したときに
            // 今日の送料設定プリセットへ差し替えると元の保存値を復元する手段が無くなる。
            // そのため編集時はこの商品を開いた時点の値へ戻し、新規追加時は従来通り設定の
            // デフォルトへ戻す。
            switch mode {
            case .add:
                shippingIncome = useFba ? 0 : settings.purchaseShippingIncomeDefault
                shippingCost = useFba ? 0 : settings.purchaseShippingCostDefault
            case .edit:
                shippingIncome = useFba ? 0 : openedShippingIncome
                shippingCost = useFba ? 0 : openedShippingCost
            }
            // FBAの切替で配送料を引くかどうかが変わるため、出品価格も入れ直す
            // (コンディション変更時に再計算する既存の挙動と揃える)。
            // startFeesFetchより前に置くこと: priceのdidSetが張るデバウンスを
            // 直後のstartFeesFetchがキャンセルするので、新しい価格で1回だけ取得できる。
            // 自動入力の一部なので、設定がオフのときは何もしない
            // (オフのときの挙動をこの機能の追加前と完全に同じに保つ)。
            if subtractShippingFromLowest, case .add = mode {
                // 算出できたときだけ入れ直す。FBA切替ではoffers/conditionが変わらないので、
                // nil(オファー無し)は新しい情報ではなく手入力価格の消失にしかならない。
                if let recalculated = autoFilledPrice() {
                    price = recalculated
                    lastAutoFilledPrice = recalculated
                }
            }
            startFeesFetch()
        }
    }
    /// FBA出品時の危険物・電池の選択。`showsDangerousGoods`かつFBAトグルONのときだけ画面に出す。
    /// 新規追加時はカタログ情報(onAppearで取得)から既定を決め、取得前・失敗時は「危険物に該当しない・電池なし」。
    @Published private(set) var dgSelection: BatterySelection
    /// 「電池・危険物に該当しないか確認してください」の注意を出すか(カタログ確認結果)。
    @Published private(set) var dgShowsCaution = false
    /// 入力欄を開いているか。
    @Published private(set) var dgExpanded = false
    /// 取得したカタログ情報。取得前・失敗時はnil。
    @Published private(set) var dgInfo: DangerousGoodsInfo?
    /// カタログの取得を終えたか(失敗を含む)。
    @Published private(set) var dgCatalogChecked = false
    /// カタログに無い電池の項目の入力欄の文字列。打ちかけ(「3.」など)を保つため文字列で持つ。
    @Published var dgBatteryCountText = ""
    @Published var dgIonCellsText = ""
    @Published var dgEnergyText = ""
    @Published var dgEnergyUnit = BatteryEnergyUnit.milliampereHour
    private var hasStartedDgCheck = false
    private var dgHazmatTouched = false
    private var dgBatteryTouched = false
    /// 利用者が自分で閉じたら、以後は勝手に開かない。
    private var dgCollapsedByUser = false

    var dgSummary: String {
        BatteryDeclaration.summary(
            hazmat: dgSelection.hazmat, choice: dgSelection.choice, composition: dgSelection.composition,
            needsBatteryInput: dgNeedsBatteryInput
        )
    }

    var dgBatteryInput: BatteryInput {
        BatteryInput(
            batteryCount: BatteryDeclaration.parseCount(dgBatteryCountText),
            ionCells: BatteryDeclaration.parseCount(dgIonCellsText),
            energyValue: BatteryDeclaration.parseNumber(
                dgEnergyText, decimalSeparator: Locale.current.decimalSeparator ?? "."
            ),
            energyUnit: dgEnergyUnit
        )
    }

    /// 出す入力欄(カタログに無い項目)。
    var dgInputFields: [BatteryInputField] {
        BatteryDeclaration.inputFields(
            hazmat: dgSelection.hazmat,
            choice: dgSelection.choice,
            composition: dgSelection.composition,
            info: dgInfo
        )
    }

    private var dgNeedsBatteryInput: Bool {
        BatteryDeclaration.inputError(fields: dgInputFields, input: dgBatteryInput) != nil
    }

    /// アプリからFBA出品できない理由(保存は可能)。
    var dgBlockReason: String? {
        BatteryDeclaration.blockReason(
            hazmat: dgSelection.hazmat,
            choice: dgSelection.choice,
            composition: dgSelection.composition,
            info: dgInfo,
            catalogChecked: dgCatalogChecked,
            input: dgBatteryInput
        )
    }

    var dgCompositionOptions: [String] {
        BatteryDeclaration.compositionOptions(catalog: dgInfo?.battery?.composition, saved: dgSelection.composition)
    }

    private var dgIsIncludedLithium: Bool {
        dgSelection.choice == .included && BatteryDeclaration.isLithium(dgSelection.composition)
    }

    /// 「電池の詳細」に出すカタログの値(付属のリチウムで値があるときだけ)。
    var dgDetailText: String? {
        guard dgIsIncludedLithium else { return nil }
        return BatteryDeclaration.detailText(
            weightGrams: dgInfo?.battery?.weightGrams,
            energyWh: dgInfo?.battery?.energyWh,
            capacityMah: dgInfo?.battery?.capacityMah
        )
    }

    /// 入力欄の下の注記。
    var dgNote: String? {
        BatteryDeclaration.note(selection: dgSelection, info: dgInfo)
    }

    /// 「なし」を選んでいるのにカタログでは電池を使う商品のときの注意。
    var dgCatalogBatteryWarning: String? {
        dgSelection.choice == .noBattery && BatteryDeclaration.catalogUsesBattery(dgInfo)
            ? BatteryDeclaration.catalogUsesBatteryNote
            : nil
    }

    func selectHazmat(_ value: String) {
        dgHazmatTouched = true
        dgSelection = BatteryDeclaration.selectingHazmat(value, in: dgSelection, info: dgInfo)
    }

    func selectBatteryChoice(_ choice: BatteryChoice?) {
        dgBatteryTouched = true
        dgSelection.choice = choice
        if choice == .included, dgSelection.composition == nil {
            dgSelection.composition = dgInfo?.battery?.composition
        }
    }

    func selectComposition(_ composition: String?) {
        dgBatteryTouched = true
        dgSelection.composition = composition
    }

    func toggleDgExpanded() {
        dgExpanded.toggle()
        dgCollapsedByUser = !dgExpanded
    }

    private func expandDgIfInputNeeded() {
        guard !dgCollapsedByUser,
              BatteryDeclaration.needsInput(
                hazmat: dgSelection.hazmat, choice: dgSelection.choice, composition: dgSelection.composition
              )
                || dgNeedsBatteryInput
        else { return }
        dgExpanded = true
    }
    /// 仕入れ価格(円)。利益セクションの入力値。
    @Published var purchasePrice: Int?
    /// 発送費用(円)。自分が実際に払う発送コスト。利益セクションの入力値。
    /// 初期値は設定の発送費用デフォルト(新規)/保存値(編集)。手数料の計算には影響しない。
    @Published var shippingCost: Int?
    /// 仕入れ日。既定は追加日。
    @Published var purchaseDate: Date
    /// 仕入先(自由文字列。未選択はnil)。
    @Published var supplier: String?
    /// 自分用の内部メモ。
    @Published var memo: String

    /// 手数料取得の状態。DisclosureGroupで内訳を展開する行の表示に使う。
    enum FeesState: Equatable {
        case idle
        case loading
        case loaded(FeesDisplay)
        /// サーバーがfees_estimate_unavailableを返した(SP-APIがその商品の手数料見積りを
        /// 返さなかった)場合。概算に逃がすと「概算」として誤った金額を信じさせてしまうため、
        /// 他のエラー(通信断・quota等)とは別扱いにして取得できなかった旨をそのまま出す。
        case unavailable(String)
    }
    /// 手数料表示用にAPI実額/アプリ内概算を統一した形。
    struct FeesDisplay: Equatable {
        let total: Int
        let breakdown: [FeesEstimateResult.FeeLine]
        /// 概算フォールバックかどうか(合計行に「(概算)」を付記する)。
        let isEstimate: Bool
        /// 概算フォールバックでFBAトグルONだがFBA手数料の目安が無く、合計に含められていないか。
        let excludesFbaFee: Bool
    }
    @Published private(set) var feesState: FeesState = .idle
    /// 手数料取得のリクエスト連番。制限チェック(restrictionCheckSequence)と同じガード方式で、
    /// 古い応答が新しい結果を後から上書きしないようにする。
    private var feesCheckSequence = 0
    /// 出品価格変更時のデバウンス用タスク。連打のたびにキャンセルし直す。
    private var feesDebounceTask: Task<Void, Never>?

    /// 開いたときの価格の取り直しの状態。見出しの行の右端に出す。
    enum PriceRefreshState: Equatable {
        case idle
        case loading
        /// 取得できなかった。どの区分が前の値のままかを持つ。
        case failed(FailedPrices)
    }
    enum FailedPrices: Equatable {
        case all
        case new
        case used
    }
    @Published private(set) var priceRefreshState: PriceRefreshState = .idle
    /// 画面に出している価格一式。保存値から始め、取り直せたら差し替える。
    @Published private(set) var priceSnapshot: PriceSnapshot
    /// 直近に自動入力した出品価格。`price`がこれと一致する間だけ「手で直していない」とみなす
    /// (lastAutoSkuと同じ考え方)。
    private var lastAutoFilledPrice: Int?
    /// 出品価格の入力欄にフォーカスがあるか(入力中の価格は差し替えない)。Viewが更新する。
    var isPriceFieldFocused = false
    /// 取り直しは1つのViewModelで1回だけ(`.task`はタブを切り替えて戻ると再実行されるため)。
    private var hasStartedPriceRefresh = false
    /// 取り直しに成功したか(片方だけの成功を含む)。編集の保存で価格一式を上書きするかの判定に使う。
    @Published private var hasRefreshedPrices = false
    /// 新規追加で、取得した時点の出品価格が最新の自動入力額になった(入れ直した/同額だった)か。
    /// そのあと手で打ち替えている途中に「最新の最安値」の行が出たり消えたりしないようにする。
    private var appliedLatestPriceOnFetch = false

    let mode: PurchaseFormMode
    /// 危険物・電池欄は出品専用で、Amazon連携中だけ出す。表示と保存が食い違わないよう、開いた時点の値で固定する。
    let showsDangerousGoods: Bool

    private let settings: SettingsStore
    private let purchaseList: PurchaseListStore
    private let apiClient: APIClient
    private let entitlements: EntitlementStore
    /// 制限チェックのリクエスト連番。コンディション連打で古いチェックの結果が後から返っても
    /// 「実行時点の最新連番と一致するときだけ反映する」ことで、新しい結果を古い結果が上書きしないようにする。
    private var restrictionCheckSequence = 0
    /// SKU組み立てに使う枝番。init時に確定した値をそのまま再生成にも使い回す
    /// (addモードは覗き見の連番、editモードは遅延採番済みの確定値)。
    private let skuSequence: Int
    /// 直近の自動生成SKU。現在の`sku`がこれと一致する間だけ「未編集」とみなし再生成する。
    /// SwiftUIのTextFieldは初期化時のprogrammatic設定とユーザー入力を区別できないため、
    /// 値の一致比較で判定する(onChangeフラグ方式は使わない)。
    private var lastAutoSku: String
    /// useFbaのdidSetがOFF復帰時に戻す値。編集時はこの商品を開いた時点の保存値
    /// (無ければ設定デフォルト)、新規追加時は設定デフォルト。addモードでは使わない。
    private let openedShippingIncome: Int
    private let openedShippingCost: Int

    var title: String? {
        switch mode {
        case .add(let draft): return draft.title
        case .edit(let item): return item.title
        }
    }

    var asin: String {
        switch mode {
        case .add(let draft): return draft.asin
        case .edit(let item): return item.asin
        }
    }

    /// 出品価格から差し引く配送料(設定「送料設定」で選択中の配送料)。FBA利用時は0
    /// (Amazonが配送するため出品者に配送料収入が無く、引くと実際より安い価格で出品してしまう)。
    var shippingToSubtract: Int {
        useFba ? 0 : settings.purchaseShippingIncomeDefault
    }

    /// 出品価格の下に表示する配送料。新規/編集のどちらでも常に表示する。
    ///
    /// 新規追加時は「実際に差し引いた額」である設定由来の値を出す。
    /// 編集時はその商品に保存されている配送料を出す: 編集では差し引きが起きておらず、
    /// 設定側で別のプリセットへ切り替えた後に開くと「出品価格790 / 配送料450」のように
    /// 辻褄の合わない数字が並んでしまうため(790は210を引いて決めた価格)。
    var shippingToDisplay: Int {
        switch mode {
        case .add: return shippingToSubtract
        case .edit: return shippingIncome ?? 0
        }
    }

    /// 設定「配送料を引いた最安値自動入力」がオンか。出品価格の自動計算にのみ使う
    /// (出品価格の下の配送料表示行はこの設定に関わらず常に出すため、表示条件には使わない)。
    var subtractShippingFromLowest: Bool {
        settings.purchaseSubtractShippingFromLowest
    }

    /// 商品セクションに表示するJANコード(ISBN-13があればそれ、無ければスキャンしたコード)。
    var janCode: String? {
        switch mode {
        case .add(let draft): return draft.isbn13 ?? draft.scannedCode
        case .edit(let item): return item.isbn13 ?? item.scannedCode
        }
    }

    /// 商品セクションに表示するランキング(スキャン時点の値)。
    var salesRank: Int? {
        switch mode {
        case .add(let draft): return draft.salesRank
        case .edit(let item): return item.salesRank
        }
    }

    /// ヘッダーの「定価」。編集時は保存値、新規追加時は下書きの値。
    var listPrice: Int? {
        switch mode {
        case .add(let draft): return draft.listPrice
        case .edit(let item): return item.listPrice
        }
    }

    /// ヘッダーの「発売日」(ISO日付文字列)。
    var releaseDate: String? {
        switch mode {
        case .add(let draft): return draft.releaseDate
        case .edit(let item): return item.releaseDate
        }
    }

    /// ヘッダーの「ブランド」。価格の取り直しでは更新しない。
    var brand: String? {
        switch mode {
        case .add(let draft): return draft.brand
        case .edit(let item): return item.brand
        }
    }

    /// 価格カード用の値(検索した時点の保存値。開いたときに取り直せたら最新の値)。
    var offersResult: OffersResult? {
        priceSnapshot.offers
    }

    /// 価格カードの簡易価格(オファーが無いときに出す)。
    var simplePrices: LandedPrices? {
        priceSnapshot.plainPrices ?? priceSnapshot.landedPrices
    }

    var sellerCounts: ProfitInputs.ConditionCounts? {
        priceSnapshot.sellerCounts
    }

    /// 価格を1つも持たない古い保存データではカードを出さない
    /// (中身の無いカードに連携の案内だけが出ると、連携済みの人に誤った案内になるため)。
    var showsOffersPanels: Bool {
        offersResult != nil || simplePrices?.new != nil || simplePrices?.used != nil
    }

    /// キャンセルボタンを出すか。編集モードは画面遷移(NavigationLink)で開くため
    /// 戻る「‹」があり二重になる。新規追加はシート表示で、消すと下スワイプ以外に
    /// 閉じる手段が無くなるため残す。
    var showsCancelButton: Bool {
        if case .add = mode { return true }
        return false
    }

    /// 商品セクションのサムネイル用画像URL。
    var imageUrl: String? {
        switch mode {
        case .add(let draft): return draft.imageUrl
        case .edit(let item): return item.imageUrl
        }
    }

    init(
        mode: PurchaseFormMode,
        settings: SettingsStore = .shared,
        purchaseList: PurchaseListStore = .shared,
        apiClient: APIClient = .shared,
        entitlements: EntitlementStore = .shared
    ) {
        self.mode = mode
        self.settings = settings
        self.purchaseList = purchaseList
        self.apiClient = apiClient
        self.entitlements = entitlements
        self.showsDangerousGoods = settings.isSpApiLinkUsable

        switch mode {
        case .add(let draft):
            // 前回フォームで保存したコンディション。一度も保存していなければ「非常に良い」。
            let initialCondition = settings.lastListingCondition ?? .usedVeryGood
            self.condition = initialCondition
            self.conditionNote = settings.listingTemplate(for: initialCondition)
            self.quantity = 1
            // shippingToSubtractはself.useFba初期化前のため使えない。同じ判定をここで書く。
            let snapshot = draft.priceSnapshot
            self.priceSnapshot = snapshot
            let initialPrice = ListingModels.autoFillListingPrice(
                offers: snapshot.offers,
                condition: initialCondition,
                shippingIncome: settings.purchaseUseFbaDefault ? 0 : settings.purchaseShippingIncomeDefault,
                subtractShipping: settings.purchaseSubtractShippingFromLowest,
                ignoresConditionGrade: settings.purchaseIgnoresConditionGrade,
                landedPrices: snapshot.landedPrices,
                plainPrices: snapshot.plainPrices
            )
            self.price = initialPrice
            self.lastAutoFilledPrice = initialPrice
            // SKUプレビュー: まだ仕入れリストへ登録していないため、連番は「消費せず覗き見る」だけにする
            // (実際の採番はadd()保存時にPurchaseListStore.add(_:)が行う)。
            let previewSequence = purchaseList.peekNextSequence(for: draft.addedAt)
            self.skuSequence = previewSequence
            let generatedSku = SkuGenerator.build(
                components: settings.listingSkuFormat,
                addedDate: draft.addedAt,
                asin: draft.asin,
                jan: draft.scannedCode,
                sequence: previewSequence,
                quantity: 1
            )
            self.sku = generatedSku
            self.lastAutoSku = generatedSku
            self.useFba = settings.purchaseUseFbaDefault
            self.dgSelection = BatterySelection(hazmat: "none", choice: .noBattery, composition: nil)
            // 前回入力した仕入れ価格から始める(同じ値段の物を続けて登録することが多いため)。
            self.purchasePrice = settings.purchaseLastPurchasePrice
            // FBA時は配送料収入も発送費用も発生しないため0で始める。
            self.shippingIncome = settings.purchaseUseFbaDefault ? 0 : settings.purchaseShippingIncomeDefault
            self.shippingCost = settings.purchaseUseFbaDefault ? 0 : settings.purchaseShippingCostDefault
            // 新規追加ではuseFbaのdidSetは従来通り設定デフォルトへ戻すため、ここは使われないが
            // 定義上どちらのモードでも初期化する必要がある。
            self.openedShippingIncome = settings.purchaseShippingIncomeDefault
            self.openedShippingCost = settings.purchaseShippingCostDefault
            self.purchaseDate = draft.addedAt
            // 前回選んだ仕入先。登録済みリストから削除されていれば「未選択」扱いにする。
            self.supplier = settings.purchaseLastSupplier.flatMap { settings.purchaseSuppliers.contains($0) ? $0 : nil }
            self.memo = ""
        case .edit(let item):
            // 旧データ(SKU枝番の採番導入前に仕入れリストへ追加された項目)は、ここで遅延採番する
            // (採番済みならそのまま返る。冪等)。
            let numberedItem = purchaseList.assignSkuSequenceIfNeeded(id: item.id) ?? item
            self.priceSnapshot = numberedItem.priceSnapshot
            // 当該アイテムの保存値。未設定(旧データ)は仕入れタブ行表示・一括出品と同じ既定「良い」。
            let initialCondition = numberedItem.condition ?? .usedGood
            self.condition = initialCondition
            self.conditionNote = numberedItem.conditionNote ?? settings.listingTemplate(for: initialCondition)
            self.quantity = numberedItem.quantity ?? 1
            self.price = numberedItem.price
            self.skuSequence = numberedItem.skuSequence ?? 1
            let generatedSku = numberedItem.sku ?? settings.listingSku(for: numberedItem)
            self.sku = generatedSku
            self.lastAutoSku = generatedSku
            let initialUseFba = numberedItem.useFba ?? settings.purchaseUseFbaDefault
            self.useFba = initialUseFba
            // 旧データ(未保存)はnone扱い。
            let savedDg = numberedItem.dangerousGoods
            self.dgSelection = BatterySelection(
                hazmat: savedDg.hazmat, choice: savedDg.batteryChoice, composition: savedDg.cellComposition,
                hazmatConfirmed: savedDg.hazmatConfirmed
            )
            if let input = numberedItem.dgBatteryInput {
                let separator = Locale.current.decimalSeparator ?? "."
                self.dgBatteryCountText = input.batteryCount.map(String.init) ?? ""
                self.dgIonCellsText = input.ionCells.map(String.init) ?? ""
                self.dgEnergyText = BatteryDeclaration.numberText(input.energyValue, decimalSeparator: separator)
                self.dgEnergyUnit = input.energyUnit
            }
            self.purchasePrice = numberedItem.purchasePrice
            // 未保存(旧データ)は設定のデフォルトで補うが、FBAなら配送料・発送費用とも0とする。
            self.shippingCost =
                numberedItem.shippingCost ?? (initialUseFba ? 0 : settings.purchaseShippingCostDefault)
            self.shippingIncome =
                numberedItem.shippingIncome ?? (initialUseFba ? 0 : settings.purchaseShippingIncomeDefault)
            // useFbaのdidSetがOFF復帰時に戻す先。この商品を開いた時点の保存値
            // (旧データで未保存なら設定デフォルト)で、上のshippingCost/shippingIncomeの
            // 初期値算出と同じ規則にする。
            self.openedShippingCost =
                numberedItem.shippingCost ?? (initialUseFba ? 0 : settings.purchaseShippingCostDefault)
            self.openedShippingIncome =
                numberedItem.shippingIncome ?? (initialUseFba ? 0 : settings.purchaseShippingIncomeDefault)
            self.purchaseDate = numberedItem.purchaseDate ?? numberedItem.addedAt
            self.supplier = numberedItem.supplier
            self.memo = numberedItem.memo ?? ""
        }
    }

    /// 現在のSKUが直近の自動生成値(lastAutoSku)と一致する場合のみ、現在のquantity/コンディションで
    /// SKUを再生成する(=ユーザー未編集のときだけ再生成する。手入力済みなら何もしない)。
    private func regenerateSkuIfNotEdited() {
        guard sku == lastAutoSku else { return }
        let newSku: String
        switch mode {
        case .add(let draft):
            newSku = SkuGenerator.build(
                components: settings.listingSkuFormat,
                addedDate: draft.addedAt,
                asin: draft.asin,
                jan: draft.scannedCode,
                sequence: skuSequence,
                quantity: quantity
            )
        case .edit(let item):
            newSku = SkuGenerator.build(
                components: settings.listingSkuFormat,
                addedDate: item.addedAt,
                asin: item.asin,
                jan: item.scannedCode,
                sequence: skuSequence,
                quantity: quantity
            )
        }
        sku = newSku
        lastAutoSku = newSku
    }

    /// 出品価格の自動入力で差し引く配送料。保存済みの商品はその商品の配送料を使う。
    private var autoFillShipping: Int {
        switch mode {
        case .add: return shippingToSubtract
        case .edit: return shippingToDisplay
        }
    }

    /// いまの価格一式・コンディション・FBAでの出品価格の自動入力額。
    private func autoFilledPrice() -> Int? {
        ListingModels.autoFillListingPrice(
            offers: priceSnapshot.offers,
            condition: condition,
            shippingIncome: autoFillShipping,
            subtractShipping: subtractShippingFromLowest,
            ignoresConditionGrade: settings.purchaseIgnoresConditionGrade,
            landedPrices: priceSnapshot.landedPrices,
            plainPrices: priceSnapshot.plainPrices
        )
    }

    /// 開いたときに最新の価格を取り直す。未連携は共有のKeepaトークンを使うため対象外。
    /// 検索タブの処理は通さずAPIを直接呼ぶ(履歴の追加・利益アラート・レビュー依頼・計測を動かさないため)。
    private func startPriceRefresh() {
        guard !hasStartedPriceRefresh,
              settings.purchaseRefreshesPricesOnOpen,
              entitlements.isPro,
              settings.isSpApiLinkUsable,
              let code = janCode, !code.isEmpty
        else { return }
        hasStartedPriceRefresh = true
        priceRefreshState = .loading
        Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await self.apiClient.search(code: code)
                self.applyRefreshedPrices(result)
            } catch {
                // 保存済みの価格で作業を続けられるため、アラートやペイウォールは出さない。
                self.priceRefreshState = .failed(.all)
            }
        }
    }

    private func applyRefreshedPrices(_ result: SearchResult) {
        guard let merged = priceSnapshot.merging(result, expectedAsin: asin) else {
            priceRefreshState = .failed(.all)
            return
        }
        priceSnapshot = merged.snapshot
        hasRefreshedPrices = true
        if !merged.newSucceeded {
            priceRefreshState = .failed(.new)
        } else if !merged.usedSucceeded {
            priceRefreshState = .failed(.used)
        } else {
            priceRefreshState = .idle
        }

        // いまの区分が失敗なら価格は前の値のままなので、入れ直したことにしない
        // (コンディションを成功した側へ変えたあとの提案まで止まらないようにする)。
        guard case .add = mode, isCurrentBucketRefreshed, let latest = autoFilledPrice() else { return }
        if latest == price {
            appliedLatestPriceOnFetch = true
        } else if PriceSnapshot.shouldReplacePrice(
            isNewItem: true,
            current: price,
            lastAutoFilled: lastAutoFilledPrice,
            isEditing: isPriceFieldFocused
        ) {
            // 同じ値は代入しない(priceのdidSetが手数料の取り直しを予約するため)。
            price = latest
            lastAutoFilledPrice = latest
            appliedLatestPriceOnFetch = true
        }
    }

    /// いまのコンディションの区分(新品/中古)を最新にできているか。
    private var isCurrentBucketRefreshed: Bool {
        switch priceRefreshState {
        case .failed(.all): return false
        case .failed(.new): return !condition.isNew
        case .failed(.used): return condition.isNew
        case .idle, .loading: return hasRefreshedPrices
        }
    }

    /// 出品価格を自動で変えなかったときに「最新の最安値」として提案する額。出さないときはnil。
    var latestPriceSuggestion: Int? {
        // 取得に失敗した区分の古い価格は「最新」と呼ばない。
        guard isCurrentBucketRefreshed, !appliedLatestPriceOnFetch,
              let latest = autoFilledPrice(), latest != price
        else { return nil }
        return latest
    }

    /// 提案の行の見出し。配送料を引いた額であれば、価格カードの最安値と違って見える理由を示す。
    var latestPriceSuggestionLabel: String {
        subtractShippingFromLowest && autoFillShipping > 0
            ? "最新の最安値(配送料を引いた額)"
            : "最新の最安値"
    }

    func applyLatestPriceSuggestion() {
        guard let latest = latestPriceSuggestion else { return }
        price = latest
        lastAutoFilledPrice = latest
    }

    var canSave: Bool {
        !sku.trimmingCharacters(in: .whitespaces).isEmpty && quantity > 0
    }

    /// 仕入先Pickerの選択肢。「未選択」(nil)+設定タブの登録済みリストに加え、
    /// 編集時の保存値がリストから削除されていても選択肢として表示する(値を消さないため)。
    var supplierOptions: [String?] {
        var options: [String?] = [nil]
        options.append(contentsOf: settings.purchaseSuppliers.map { $0 as String? })
        if let supplier, !settings.purchaseSuppliers.contains(supplier) {
            options.append(supplier)
        }
        return options
    }

    /// フォーム表示時に呼ぶ。制限チェックの実行条件(Pro+SP-API連携済み)を満たさなければ
    /// `.unavailable`のままセクション自体を出さない(Keepa経路ユーザーのフォームを汚さない)。
    func onAppear() {
        startRestrictionCheck()
        startFeesFetch()
        startDangerousGoodsCheck()
        startPriceRefresh()
    }

    /// カタログの電池・危険物情報を取得する(SP-API連携済みのみ。プランは問わない)。新規追加と未回答の商品では申告の既定を決め、
    /// 回答済みの商品の編集では保存済みの選択を変えない(「未確認」の旧データだけ画面上でカタログの値を入れる)。
    /// 取得失敗は不明扱いで、注意の1行を出す。
    private func startDangerousGoodsCheck() {
        expandDgIfInputNeeded()
        guard !hasStartedDgCheck, settings.isSpApiLinkUsable else { return }
        hasStartedDgCheck = true
        let checkAsin = asin
        // 一度も回答していない商品(未連携で保存したものなど)は、新規と同じくカタログの値を初期値にする。
        let isNewItem: Bool
        switch mode {
        case .add: isNewItem = true
        case .edit(let item): isNewItem = item.dgHazmat == nil
        }
        Task { [weak self] in
            guard let self else { return }
            let info = try? await self.apiClient.dangerousGoodsInfo(asin: checkAsin)
            self.dgSelection = BatteryDeclaration.applyingCatalog(
                info,
                to: self.dgSelection,
                isNewItem: isNewItem,
                hazmatTouched: self.dgHazmatTouched,
                batteryTouched: self.dgBatteryTouched
            )
            self.dgInfo = info
            self.dgCatalogChecked = true
            self.dgShowsCaution = DangerousGoodsDeclaration.shouldShowCaution(from: info)
            self.expandDgIfInputNeeded()
        }
    }

    /// 「再確認」ボタンからの再チェック(failed時)。挙動はstartRestrictionCheckと同じ。
    func retryRestrictionCheck() {
        startRestrictionCheck()
    }

    /// 出品制限チェックを開始する。Pro+SP-API連携済みのときだけAPIを呼ぶ。
    /// コンディション変更で連打されても、実行完了時点の連番が最新でなければ結果を捨てる
    /// (古いチェックが後から返って新しい結果を上書きしないようにするガード)。
    private func startRestrictionCheck() {
        guard entitlements.isPro && settings.isListingReady else {
            restrictionState = .unavailable
            return
        }
        restrictionCheckSequence += 1
        let sequence = restrictionCheckSequence
        let checkAsin = asin
        let checkCondition = condition
        restrictionState = .checking
        Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await self.apiClient.listingsRestrictions(
                    asin: checkAsin,
                    condition: checkCondition.rawValue
                )
                guard sequence == self.restrictionCheckSequence else { return }
                if result.restricted {
                    self.restrictionState = .restricted(message: result.message, approvalUrl: result.approvalUrl)
                } else {
                    self.restrictionState = .allowed
                }
            } catch {
                guard sequence == self.restrictionCheckSequence else { return }
                self.restrictionState = .failed(error.localizedDescription)
            }
        }
    }

    /// 数量倍した値。明細と粗利益は合計で見せる(入力欄は1個あたりのまま)。
    func multiplied(_ amount: Int) -> Int { amount * quantity }

    /// 明細に出す各項目(すべて数量倍済み)。入力欄の値は1個あたりなのでここで掛ける。
    var totalPrice: Int? { price.map { $0 * quantity } }
    var totalShippingIncome: Int { (shippingIncome ?? 0) * quantity }
    /// 仕入れ価格が未入力なら0円として扱う(保存値は未入力のまま)。
    var totalPurchasePrice: Int { (purchasePrice ?? 0) * quantity }
    var totalShippingCost: Int { (shippingCost ?? 0) * quantity }

    /// 粗利益(数量倍)。= 数量 × (出品価格 + 配送料 − 仕入れ価格 − 手数料 − 発送費用)。
    /// 仕入れ価格が未入力なら0円として計算する。出品価格が未入力、または手数料が未取得(idle/loading/unavailable)の間は
    /// 計算せずnilを返す(呼び出し側は「—」表示にする)。
    var grossProfit: Int? {
        guard let price, case .loaded(let display) = feesState else { return nil }
        let perUnit = price + (shippingIncome ?? 0) - (purchasePrice ?? 0) - display.total - (shippingCost ?? 0)
        return perUnit * quantity
    }

    /// 粗利益の下に「FBA手数料は含まれていません」を出すか。
    var showsFbaFeeExcludedNote: Bool {
        guard case .loaded(let display) = feesState else { return false }
        return display.excludesFbaFee && grossProfit != nil
    }

    /// フォーム表示時・FBAトグル切替時に呼ぶ即時実行版(デバウンスしない)。
    private func startFeesFetch() {
        feesDebounceTask?.cancel()
        feesDebounceTask = nil
        performFeesFetch()
    }

    /// 出品価格変更時に呼ぶ。0.5秒デバウンスしてから実行する(連打のたびに無駄打ちしないため。
    /// 制限チェックの連番ガードとは別に、こちらはTask.sleep+キャンセルで間引く)。
    private func scheduleFeesFetch() {
        feesDebounceTask?.cancel()
        feesDebounceTask = Task { [weak self] in
            try? await Task.sleep(nanoseconds: 500_000_000)
            guard !Task.isCancelled else { return }
            self?.performFeesFetch()
        }
    }

    /// 手数料取得の本体。SP-API連携済みならAPIで実額、未連携は
    /// 通信せずアプリ内概算にフォールバックする。制限チェックと同じ連番ガードで、
    /// 古い応答(コンディション連打・価格連打)が新しい結果を後から上書きしないようにする。
    private func performFeesFetch() {
        guard let price else {
            feesState = .idle
            return
        }
        feesCheckSequence += 1
        let sequence = feesCheckSequence
        let checkAsin = asin
        let checkPrice = price
        let checkFba = useFba
        let checkFeeInfo: FeeInfo?
        let checkFbaFee: Int?
        switch mode {
        case .add(let draft):
            checkFeeInfo = draft.feeInfo
            checkFbaFee = draft.fbaFee
        case .edit(let item):
            checkFeeInfo = item.feeInfo
            checkFbaFee = item.fbaFee
        }
        // 販売手数料の計算基礎は「出品価格+配送料」であって発送費用ではない。
        let checkShipping = shippingIncome ?? 0

        guard settings.isSpApiLinkUsable else {
            feesState = .loaded(Self.estimateFeesDisplay(price: checkPrice, shipping: checkShipping, fba: checkFba, feeInfo: checkFeeInfo, fbaFee: checkFbaFee))
            return
        }

        feesState = .loading
        Task { [weak self] in
            guard let self else { return }
            do {
                let result = try await self.apiClient.feesEstimate(
                    asin: checkAsin,
                    price: checkPrice,
                    fba: checkFba,
                    shipping: checkShipping
                )
                guard sequence == self.feesCheckSequence else { return }
                self.feesState = .loaded(FeesDisplay(
                    total: result.total,
                    breakdown: result.breakdown,
                    isEstimate: false,
                    excludesFbaFee: false
                ))
            } catch {
                guard sequence == self.feesCheckSequence else { return }
                if case APIClientError.feesEstimateUnavailable(let message) = error {
                    // SP-APIがその商品の手数料見積りを返さなかった(例: FBA用の梱包サイズ・重量が
                    // カタログに未登録)。概算に逃がすと実際とは違う金額を「概算」として
                    // 信じさせてしまうため、他のエラーとは別に取得できなかった旨をそのまま出す。
                    self.feesState = .unavailable(message ?? "この商品の手数料情報を取得できませんでした。")
                } else {
                    // それ以外のAPI失敗(通信断・quota等)は概算フォールバックに切り替える
                    // (「取得できません」で詰まらせない)。
                    self.feesState = .loaded(Self.estimateFeesDisplay(price: checkPrice, shipping: checkShipping, fba: checkFba, feeInfo: checkFeeInfo, fbaFee: checkFbaFee))
                }
            }
        }
    }

    /// アプリ内概算: 販売手数料(Keepa経路ならカテゴリ料率、無ければ書籍想定の15.4%。出品価格+配送料が基礎) +
    /// カテゴリ成約料140円(メディア系または不明のときのみ。非メディアと判明していれば0円) +
    /// 消費税(小計の10%)。FBAトグルONで目安(fbaFee。税込み)があれば足す。
    /// 無ければ合計に含めず、含まれていないことを画面に出す。
    private static func estimateFeesDisplay(price: Int, shipping: Int, fba: Bool, feeInfo: FeeInfo?, fbaFee: Int?) -> FeesDisplay {
        let fees = ListingModels.estimateFees(price: price, shipping: shipping, feeInfo: feeInfo)
        let referral = fees.referral
        let closing = fees.closing
        let tax = fees.tax
        // 料率がカテゴリ由来のときだけ割合をラベルに出す(固定15.4%と誤解させないため)。
        let referralLabel: String
        if feeInfo?.referralFeePercent != nil {
            let r = fees.ratePercent
            referralLabel = "販売手数料(\(r == r.rounded() ? String(Int(r)) : String(r))%)"
        } else {
            referralLabel = "販売手数料"
        }
        var breakdown: [FeesEstimateResult.FeeLine] = [
            .init(type: "referral", label: referralLabel, amount: referral),
        ]
        if closing > 0 {
            breakdown.append(.init(type: "closing", label: "カテゴリ成約料", amount: closing))
        }
        breakdown.append(.init(type: "tax", label: "消費税", amount: tax))
        // 税込みの額なので消費税の計算には含めない。
        var total = fees.total
        if fba, let fbaFee {
            breakdown.append(.init(type: "fba", label: "FBA手数料", amount: fbaFee))
            total += fbaFee
        }
        return FeesDisplay(
            total: total,
            breakdown: breakdown,
            isEstimate: true,
            excludesFbaFee: fba && fbaFee == nil
        )
    }

    /// 保存(緑チェック)。新規追加時はPurchaseListStoreへ登録し、編集時は上書きする。
    /// 直近コンディションはSettingsStoreへ記憶し、次回の新規追加フォームの初期値にする。
    /// 仕入先も選択していればlastSupplierへ記憶する(lastListingConditionと同じ作法)。
    /// 仕入れ価格も同様に記憶する。
    func save() {
        let trimmedSku = sku.trimmingCharacters(in: .whitespaces)
        let trimmedMemo = memo.trimmingCharacters(in: .whitespacesAndNewlines)
        let memoToSave = trimmedMemo.isEmpty ? nil : trimmedMemo
        let dg = BatteryDeclaration.declaration(
            hazmat: dgSelection.hazmat, choice: dgSelection.choice, composition: dgSelection.composition,
            hazmatConfirmed: dgSelection.hazmatConfirmed
        )
        // 入力が1つも無ければ保存しない。材質を変えても入力は残す。
        let batteryInput = dgBatteryInput
        let batteryInputToSave = batteryInput.batteryCount == nil && batteryInput.ionCells == nil
            && batteryInput.energyValue == nil ? nil : batteryInput
        settings.lastListingCondition = condition
        if let supplier {
            settings.purchaseLastSupplier = supplier
        }
        // 次回の新規追加で初期値にする。未入力で保存したら記憶も消し、次回も未入力で始める。
        settings.purchaseLastPurchasePrice = purchasePrice

        // 利用者が回答していない値は保存せず元の値を引き継ぐ。
        let original: PurchaseListItem
        switch mode {
        case .add(let draft): original = draft
        case .edit(let item): original = item
        }
        // 欄を出していても、未回答の商品でカタログも取れず何も触っていなければ未回答のままにする
        // (確認していない既定値を回答済みにすると、一括出品の直前の確認が働かなくなる)。
        let isUntouchedUnanswered = original.dgHazmat == nil && !dgHazmatTouched && !dgBatteryTouched
            && dgInfo == nil && batteryInputToSave == nil
        let savesDangerousGoods = showsDangerousGoods && !isUntouchedUnanswered
        let hazmatToSave = savesDangerousGoods ? dg.hazmat : original.dgHazmat
        let hazmatConfirmedToSave = savesDangerousGoods ? dg.hazmatConfirmed : original.dgHazmatConfirmed
        let batteriesToSave = savesDangerousGoods ? dg.batteries : original.dgBatteries
        let batteriesIncludedToSave = savesDangerousGoods ? dg.batteriesIncluded : original.dgBatteriesIncluded
        let cellCompositionToSave = savesDangerousGoods ? dg.cellComposition : original.dgCellComposition
        let dgBatteryInputToSave = savesDangerousGoods ? batteryInputToSave : original.dgBatteryInput

        switch mode {
        case .add(let draft):
            var itemToAdd = draft
            itemToAdd.condition = condition
            itemToAdd.price = price
            itemToAdd.quantity = quantity
            itemToAdd.conditionNote = conditionNote
            itemToAdd.sku = trimmedSku
            itemToAdd.useFba = useFba
            itemToAdd.dgHazmat = hazmatToSave
            itemToAdd.dgHazmatConfirmed = hazmatConfirmedToSave
            itemToAdd.dgBatteries = batteriesToSave
            itemToAdd.dgBatteriesIncluded = batteriesIncludedToSave
            itemToAdd.dgCellComposition = cellCompositionToSave
            itemToAdd.dgBatteryInput = dgBatteryInputToSave
            itemToAdd.purchasePrice = purchasePrice
            itemToAdd.shippingCost = shippingCost
            itemToAdd.shippingIncome = shippingIncome
            itemToAdd.purchaseDate = purchaseDate
            itemToAdd.supplier = supplier
            itemToAdd.memo = memoToSave
            itemToAdd.offersResult = priceSnapshot.offers
            itemToAdd.landedPrices = priceSnapshot.landedPrices
            itemToAdd.plainPrices = priceSnapshot.plainPrices
            itemToAdd.sellerCounts = priceSnapshot.sellerCounts
            purchaseList.add(itemToAdd)
        case .edit(let item):
            // update(...)は渡さなかった新フィールドをnilで上書きする仕様のため、
            // 変更していないフィールドも含めて必ず全て明示的に渡す。
            // pricesだけは逆で、nilなら保存値を残すため、取り直せたときだけ渡す。
            purchaseList.update(
                id: item.id,
                condition: condition,
                price: price,
                quantity: quantity,
                conditionNote: conditionNote,
                sku: trimmedSku,
                useFba: useFba,
                dgHazmat: hazmatToSave,
                dgHazmatConfirmed: hazmatConfirmedToSave,
                dgBatteries: batteriesToSave,
                dgBatteriesIncluded: batteriesIncludedToSave,
                dgCellComposition: cellCompositionToSave,
                dgBatteryInput: dgBatteryInputToSave,
                purchasePrice: purchasePrice,
                shippingCost: shippingCost,
                shippingIncome: shippingIncome,
                purchaseDate: purchaseDate,
                supplier: supplier,
                memo: memoToSave,
                prices: hasRefreshedPrices ? priceSnapshot : nil
            )
        }
    }
}

struct PurchaseFormView: View {
    @StateObject private var viewModel: PurchaseFormViewModel
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    /// キーボードを表示するTextField/TextEditorのフォーカス対象。キーボードツールバーの「完了」で
    /// nilにしてフォーカスを外す(numberPadにはReturnキーが無いため。ListingFormViewと同方式。
    /// sku/memo/conditionNoteは通常キーボードだが、同じ「完了」ボタンで統一して閉じられるようにする)。
    private enum Field: Hashable {
        case price
        case sku
        case purchasePrice
        case memo
        case conditionNote
        case batteryCount
        case ionCells
        case batteryEnergy
    }
    @FocusState private var focusedField: Field?

    /// キーボードを閉じる。複数行TextField(axis: .vertical)やTextEditorでは@FocusStateを
    /// nilにするだけでは閉じない(日本語入力の変換中は特に残る)ため、
    /// first responderの解除も併せて行う。
    private func dismissKeyboard() {
        focusedField = nil
        UIApplication.shared.sendAction(
            #selector(UIResponder.resignFirstResponder),
            to: nil,
            from: nil,
            for: nil
        )
    }

    /// 金額表示の共通フォーマット(「1,234円」形式)。
    private static let currencyFormatter: NumberFormatter = {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.usesGroupingSeparator = true
        return formatter
    }()

    private static func currencyText(_ amount: Int) -> String {
        (currencyFormatter.string(from: NSNumber(value: amount)) ?? String(amount)) + "円"
    }

    init(mode: PurchaseFormMode) {
        _viewModel = StateObject(wrappedValue: PurchaseFormViewModel(mode: mode))
    }

    var body: some View {
        // Formは角丸の箱と灰色の背景が付くため、検索タブに合わせてplainのListにする。
        List {
            ProductSummaryHeader(
                imageUrl: viewModel.imageUrl,
                title: viewModel.title,
                jan: viewModel.janCode,
                asin: viewModel.asin,
                salesRank: viewModel.salesRank,
                listPrice: viewModel.listPrice,
                releaseDate: viewModel.releaseDate,
                brand: viewModel.brand,
                dateLabel: "仕入れ日",
                // ラベルに合わせて仕入れ日(仕入れ情報で変更できる値)を出す。
                // 追加日のままだと、仕入れ日を変えたときに食い違った日付が並んでしまう。
                date: viewModel.purchaseDate
            ) {
                restrictionBadge
            }
            .listRowInsets(EdgeInsets())
            // 区切り線はタイトルの文字位置から始まり中途半端になるため出さない。
            .listRowSeparator(.hidden)

            if viewModel.showsOffersPanels {
                OffersPanelsRow(
                    offers: viewModel.offersResult,
                    simpleNew: viewModel.simplePrices?.new,
                    simpleUsed: viewModel.simplePrices?.used,
                    sellerCounts: viewModel.sellerCounts
                )
                // 下はカードの影が切れないように空ける。
                .listRowInsets(EdgeInsets(top: 0, leading: 0, bottom: 8, trailing: 0))
                .listRowSeparator(.hidden)
            }

            sectionHeading("出品内容", status: priceRefreshStatusText)

            Group {
                HStack {
                    Text("出品価格")
                    Spacer()
                    // 単位はラベルではなく入力欄の直後に置き「1,200円」と読める並びにする。
                    HStack(spacing: 0) {
                        TextField("出品価格", value: $viewModel.price, format: .number)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                            .frame(width: 120)
                            .focused($focusedField, equals: .price)
                        Text("円")
                    }
                }

                // 手で直した価格や保存済みの価格は自動で変えないため、最新の額を示してタップで入れられるようにする。
                if let suggestion = viewModel.latestPriceSuggestion {
                    HStack {
                        Text("\(viewModel.latestPriceSuggestionLabel) \(Self.currencyText(suggestion))")
                            .foregroundColor(.secondary)
                        Spacer()
                        Button("この価格にする") {
                            // 先に閉じる。入力中の文字列の確定が、入れた価格を上書きしないようにするため。
                            dismissKeyboard()
                            viewModel.applyLatestPriceSuggestion()
                        }
                        // 既定のままだとListの行全体が押せるようになるため。
                        .buttonStyle(.borderless)
                    }
                    .font(.footnote)
                }

                // 配送料を出品価格の直下に常時示す(自動入力のオン/オフ・新規/編集を問わない)。
                // 新規追加は設定由来、編集はその商品の保存値(shippingToDisplay参照)。変更はできない。
                HStack {
                    Text("配送料")
                    Spacer()
                    Text(Self.currencyText(viewModel.shippingToDisplay))
                }
                .font(.footnote)
                .foregroundColor(.secondary)

                // 仕入れ価格・粗利益は配送料に続けて置き、金額に関する行をまとめて見せる。
                HStack {
                    Text("仕入れ価格")
                    Spacer()
                    HStack(spacing: 0) {
                        TextField("仕入れ価格", value: $viewModel.purchasePrice, format: .number)
                            .keyboardType(.numberPad)
                            .multilineTextAlignment(.trailing)
                            .frame(width: 120)
                            .focused($focusedField, equals: .purchasePrice)
                        Text("円")
                    }
                }

                profitDisclosure

                Picker("コンディション", selection: $viewModel.condition) {
                    ForEach(ListingConditionType.allCases) { condition in
                        Text(condition.displayName).tag(condition)
                    }
                }
                .pickerStyle(.menu)

                // コンディション説明。設定タブのテンプレートを自動適用し、この商品だけ個別に編集できる。
                TextField("コンディション説明", text: $viewModel.conditionNote, axis: .vertical)
                    .lineLimit(1...6)
                    .focused($focusedField, equals: .conditionNote)

                HStack {
                    Text("SKU")
                    Spacer()
                    TextField("SKU", text: $viewModel.sku)
                        .textInputAutocapitalization(.characters)
                        .disableAutocorrection(true)
                        .multilineTextAlignment(.trailing)
                        .font(.caption)
                        .focused($focusedField, equals: .sku)
                }

                Stepper("数量: \(viewModel.quantity)", value: $viewModel.quantity, in: 1...99)

                Toggle("FBAを利用", isOn: $viewModel.useFba)

                // FBA出品ではAmazonが危険物規制・電池の申告を必須とするため、FBAのときだけ選ばせる。
                if viewModel.useFba && viewModel.showsDangerousGoods {
                    dangerousGoodsRows
                }
            }
            .modifier(FieldRowStyle())

            purchaseInfoSection
        }
        .listStyle(.plain)
        // 既定の最小の高さ(44)があると見出しの行まで広がるため外し、入力欄の行はFieldRowStyleで高さを確保する。
        .environment(\.defaultMinListRowHeight, 1)
        .navigationTitle("仕入れ内容")
        .navigationBarTitleDisplayMode(.inline)
        // numberPadキーボードにはReturnキーが無く閉じる手段が無いため、キーボード上に「完了」を出す。
        .toolbar {
            ToolbarItemGroup(placement: .keyboard) {
                Spacer()
                Button("完了") { dismissKeyboard() }
            }
            ToolbarItem(placement: .cancellationAction) {
                // キャンセル・スワイプ閉じは登録しない(saveを呼ばずに閉じるだけ)。
                // 編集モードは戻る「‹」があり二重になるため出さない(showsCancelButton参照)。
                if viewModel.showsCancelButton {
                    Button("キャンセル") { dismiss() }
                }
            }
            ToolbarItem(placement: .confirmationAction) {
                // 保存(緑チェックマーク)。押したら保存して閉じる。「出品する」ボタンは無い。
                Button {
                    viewModel.save()
                    dismiss()
                } label: {
                    Image(systemName: "checkmark")
                        .foregroundColor(.green)
                }
                .disabled(!viewModel.canSave)
            }
        }
        .task {
            viewModel.onAppear()
        }
        .onChange(of: focusedField) { field in
            viewModel.isPriceFieldFocused = field == .price
        }
    }

    /// 危険物・電池の行。普段は要約の1行だけで、タップで入力欄を開く。
    /// 出品できない理由と注意は、閉じていても見えるようにする。
    @ViewBuilder
    private var dangerousGoodsRows: some View {
        Button {
            dismissKeyboard()
            viewModel.toggleDgExpanded()
        } label: {
            HStack {
                Text("危険物・電池")
                Spacer()
                Text(viewModel.dgSummary)
                    .foregroundColor(.secondary)
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
                Image(systemName: viewModel.dgExpanded ? "chevron.up" : "chevron.down")
                    .font(.caption)
                    .foregroundColor(.secondary)
            }
            .frame(maxWidth: .infinity, minHeight: 44)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityLabel("危険物・電池")
        .accessibilityValue("\(viewModel.dgSummary)、\(viewModel.dgExpanded ? "開いています" : "閉じています")")
        // 行全体を押せるように、上下の余白の分もボタンの高さに含める(高さは他の行と同じ44以上)。
        .listRowInsets(EdgeInsets(top: 0, leading: 12, bottom: 0, trailing: 12))

        if viewModel.dgExpanded {
            HStack {
                Text("危険物")
                Picker("危険物", selection: Binding(
                    get: { viewModel.dgSelection.hazmat },
                    set: { viewModel.selectHazmat($0) }
                )) {
                    // 未選択は、選ぶ前だけメニューに出す。
                    if viewModel.dgSelection.hazmat == "unconfirmed" {
                        Text("選んでください").tag("unconfirmed")
                    }
                    Text("該当しない").tag("none")
                    Text("該当する").tag("applicable")
                }
                .pickerStyle(.segmented)
            }
            if viewModel.dgInfo?.hazmatUnknown == true {
                Text(BatteryDeclaration.hazmatUnknownNote)
                    .font(.footnote)
                    .foregroundColor(.secondary)
            }
            HStack {
                Text("電池")
                // 未確認(nil)はどれも選ばれていない状態で出す。
                Picker("電池", selection: Binding(
                    get: { viewModel.dgSelection.choice },
                    set: { viewModel.selectBatteryChoice($0) }
                )) {
                    ForEach(BatteryChoice.allCases, id: \.self) { choice in
                        Text(choice.displayName).tag(Optional(choice))
                    }
                }
                .pickerStyle(.segmented)
            }
            if viewModel.dgSelection.choice == .included {
                Picker("電池の材質", selection: Binding(
                    get: { viewModel.dgSelection.composition },
                    set: { viewModel.selectComposition($0) }
                )) {
                    if viewModel.dgSelection.composition == nil {
                        Text("選んでください").tag(String?.none)
                    }
                    ForEach(viewModel.dgCompositionOptions, id: \.self) { composition in
                        Text(BatteryDeclaration.displayName(of: composition)).tag(Optional(composition))
                    }
                }
                .pickerStyle(.menu)
            }
            if let detail = viewModel.dgDetailText {
                HStack {
                    Text("電池の詳細")
                    Spacer()
                    Text(detail)
                        .foregroundColor(.secondary)
                }
            }
            if let note = viewModel.dgNote {
                Text(note)
                    .font(.footnote)
                    .foregroundColor(.secondary)
            }
            batteryInputRows
        }

        if let warning = viewModel.dgCatalogBatteryWarning {
            dangerousGoodsWarning(warning)
        }
        if let reason = viewModel.dgBlockReason {
            dangerousGoodsWarning(reason)
        } else if viewModel.dgShowsCaution {
            dangerousGoodsWarning(DangerousGoodsDeclaration.cautionMessage)
        }
    }

    /// Amazonのカタログに無い項目の入力欄(足りないものだけ)。
    @ViewBuilder
    private var batteryInputRows: some View {
        let fields = viewModel.dgInputFields
        if !fields.isEmpty {
            Text(BatteryDeclaration.missingInputNote)
                .font(.footnote)
                .foregroundColor(.secondary)
                .fixedSize(horizontal: false, vertical: true)
        }
        if fields.contains(.batteryCount) {
            batteryCountRow(.batteryCount, text: $viewModel.dgBatteryCountText, field: .batteryCount)
        }
        if fields.contains(.ionCells) {
            VStack(alignment: .leading, spacing: 2) {
                batteryCountRow(.ionCells, text: $viewModel.dgIonCellsText, field: .ionCells)
                Text("電池の電圧が3.6〜3.85Vなら1、7.2〜7.7Vなら2")
                    .font(.caption)
                    .foregroundColor(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
        if fields.contains(.energy) {
            HStack {
                Text(BatteryInputField.energy.label)
                    .fixedSize()
                // 幅320でも欄の名前が折り返さないよう、入力欄は残りの幅にする。
                TextField(BatteryInputField.energy.label, text: $viewModel.dgEnergyText, prompt: Text("未入力"))
                    .keyboardType(.decimalPad)
                    .multilineTextAlignment(.trailing)
                    .frame(minHeight: 32)
                    .focused($focusedField, equals: .batteryEnergy)
                Picker("単位", selection: $viewModel.dgEnergyUnit) {
                    ForEach(BatteryEnergyUnit.allCases, id: \.self) { unit in
                        Text(unit.symbol).tag(unit)
                    }
                }
                .pickerStyle(.segmented)
                .frame(width: 104)
            }
        }
    }

    private func batteryCountRow(_ input: BatteryInputField, text: Binding<String>, field: Field) -> some View {
        HStack {
            Text(input.label)
            Spacer()
            HStack(spacing: 0) {
                TextField(input.label, text: text, prompt: Text("未入力"))
                    .keyboardType(.numberPad)
                    .multilineTextAlignment(.trailing)
                    .frame(width: 120)
                    .focused($focusedField, equals: field)
                Text("個")
            }
        }
    }

    private func dangerousGoodsWarning(_ message: String) -> some View {
        Text(message)
            .font(.footnote)
            .foregroundColor(.orange)
    }

    private var priceRefreshStatusText: String? {
        switch viewModel.priceRefreshState {
        case .idle: return nil
        case .loading: return "最新の価格を取得中…"
        case .failed(.all): return "最新の価格を取得できませんでした"
        case .failed(.new): return "新品の最新価格を取得できませんでした"
        case .failed(.used): return "中古の最新価格を取得できませんでした"
        }
    }

    /// ヘッダーに出す出品制限バッジ。検索タブと同じく、制限ありのときだけ警告を出す
    /// (確認できなかったときは再確認の手段として同じ位置にボタンを出す)。
    /// 保存はブロックしない(制限があっても仕入れ登録は可能。出品時のブロックは一括出品側が担う)。
    @ViewBuilder
    private var restrictionBadge: some View {
        switch viewModel.restrictionState {
        case .unavailable, .checking, .allowed:
            EmptyView()
        case .restricted(_, let approvalUrl):
            if let url = approvalUrl.flatMap(URL.init(string:)) {
                Button {
                    openURL(url)
                } label: {
                    ListingRestrictedBadge()
                }
                // 既定のままだとListの行全体が押せるようになるため。
                .buttonStyle(.borderless)
                .accessibilityHint("許可の申請ページを開きます")
            } else {
                ListingRestrictedBadge()
            }
        case .failed:
            Button {
                viewModel.retryRestrictionCheck()
            } label: {
                VStack(spacing: 2) {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 18))
                    Text("再確認")
                        .font(.system(size: 10))
                        .fontWeight(.bold)
                }
                .foregroundColor(.secondary)
                .padding(.trailing, 4)
            }
            .buttonStyle(.borderless)
            .accessibilityLabel("出品制限を確認できませんでした。再確認します")
        }
    }

    /// 見出しの行。Sectionの標準ヘッダーは上の余白が大きいため、小さい文字の行にする。
    /// statusは右端に出す。行を足すと開いた直後に入力欄が上下に動くため、見出しの行の中に置く。
    private func sectionHeading(_ title: String, status: String? = nil) -> some View {
        HStack {
            Text(title)
            Spacer()
            if let status {
                Text(status)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
        }
        .font(.caption)
        .foregroundColor(.secondary)
        .listRowInsets(EdgeInsets(top: 8, leading: 12, bottom: 2, trailing: 12))
        .listRowSeparator(.hidden)
        // 行の白い背景が、すぐ上の価格カードの影を切ってしまうため透明にする。
        .listRowBackground(Color.clear)
    }

    /// 粗利益の折りたたみ。タップで明細が開き、明細の中の手数料はさらに入れ子で開く。
    /// 明細は小さめの文字・行間を詰める・区切り線なし(DisclosureGroup1つを1行に収めるため、
    /// Formの行区切りは自動的に入らない)。
    private var profitDisclosure: some View {
        DisclosureGroup {
            VStack(spacing: 2) {
                profitDetailRow("出品価格", viewModel.totalPrice)
                profitDetailRow("配送料", viewModel.totalShippingIncome)
                profitDetailRow("仕入れ価格", viewModel.totalPurchasePrice, isCost: true)
                profitDetailRow("発送費用", viewModel.totalShippingCost, isCost: true)
                feesDisclosure
            }
            .padding(.top, 2)
        } label: {
            VStack(alignment: .leading, spacing: 2) {
                HStack {
                    Text("粗利益")
                    Spacer()
                    Text(viewModel.grossProfit.map(Self.currencyText) ?? "—")
                }
                if viewModel.showsFbaFeeExcludedNote {
                    Text("FBA手数料は含まれていません")
                        .font(.caption)
                        .foregroundColor(.secondary)
                }
            }
        }
    }

    /// 明細の1行。出ていくお金(isCost)は赤字にする。
    private func profitDetailRow(_ label: String, _ amount: Int?, isCost: Bool = false) -> some View {
        HStack {
            Text(label)
            Spacer()
            Text(amount.map(Self.currencyText) ?? "—")
        }
        .font(.footnote)
        .foregroundColor(isCost ? .red : .primary)
    }

    /// 明細の中の手数料。取得できていれば内訳を入れ子で開ける。
    /// 内訳は取得できた項目をそのまま並べるため、FBA利用時はFBA手数料も含まれる。
    @ViewBuilder
    private var feesDisclosure: some View {
        switch viewModel.feesState {
        case .loaded(let display):
            DisclosureGroup {
                VStack(spacing: 2) {
                    ForEach(display.breakdown, id: \.type) { line in
                        profitDetailRow(line.label, viewModel.multiplied(line.amount), isCost: true)
                    }
                    if display.excludesFbaFee {
                        HStack {
                            Text("FBA手数料")
                            Spacer()
                            Text("不明")
                        }
                        .font(.footnote)
                        .foregroundColor(.red)
                    }
                }
                .padding(.top, 2)
            } label: {
                HStack {
                    Text("手数料")
                    Spacer()
                    Text(Self.currencyText(viewModel.multiplied(display.total))
                         + (display.isEstimate ? "(概算)" : ""))
                }
                .font(.footnote)
                .foregroundColor(.red)
            }

        case .idle:
            profitDetailRow("手数料", nil, isCost: true)

        case .loading:
            HStack {
                Text("手数料")
                Spacer()
                ProgressView()
                    .controlSize(.small)
            }
            .font(.footnote)
            .foregroundColor(.red)

        case .unavailable(let message):
            HStack(alignment: .top) {
                Text("手数料")
                Spacer()
                Text(message)
                    .multilineTextAlignment(.trailing)
            }
            .font(.footnote)
            .foregroundColor(.red)
        }
    }

    /// 仕入れ情報: 仕入れ日・仕入先・自分用メモ(出品には使わない)。
    @ViewBuilder
    private var purchaseInfoSection: some View {
        sectionHeading("仕入れ情報")

        Group {
            DatePicker(
                "仕入れ日",
                selection: $viewModel.purchaseDate,
                displayedComponents: [.date, .hourAndMinute]
            )

            Picker("仕入先", selection: $viewModel.supplier) {
                ForEach(viewModel.supplierOptions, id: \.self) { option in
                    Text(option ?? "未選択").tag(option)
                }
            }
            .pickerStyle(.menu)

            TextField("メモ", text: $viewModel.memo, axis: .vertical)
                .lineLimit(1...6)
                .focused($focusedField, equals: .memo)
        }
        .modifier(FieldRowStyle())
    }
}

/// 仕入れ内容の入力欄の行の体裁。余白を詰めつつ、指で押せる高さ(44pt)は残す。
private struct FieldRowStyle: ViewModifier {
    func body(content: Content) -> some View {
        content
            .frame(minHeight: 32)
            .listRowInsets(EdgeInsets(top: 6, leading: 12, bottom: 6, trailing: 12))
            // 既定では行の中身によって線の始まりがずれるため、文字の左端に揃える。
            .alignmentGuide(.listRowSeparatorLeading) { _ in 0 }
    }
}
