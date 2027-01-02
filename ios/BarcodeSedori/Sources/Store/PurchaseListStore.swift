import Foundation
import Combine

/// 「仕入れ」タブの仕入れリストをファイル(Documents配下のJSON)に永続化する。
/// ScanHistoryStoreと同じ方式(端末ローカルのみ・サーバー保存なし)。
final class PurchaseListStore: ObservableObject {
    static let shared = PurchaseListStore()

    /// SKU枝番の日次連番。仕入れリストに追加した順に採番し、追加日が変わったらリセットする
    /// (出品日基準の設定タブskuLastDate/skuLastSequenceとは別系統のキー)。
    private enum SequenceKeys {
        static let lastDate = "purchaseList.skuSeqLastDate"
        static let lastSequence = "purchaseList.skuSeqLastSequence"
    }

    @Published private(set) var items: [PurchaseListItem] = []

    private let fileURL: URL
    private let encoder: JSONEncoder
    private let decoder: JSONDecoder
    private let defaults: UserDefaults

    init(fileManager: FileManager = .default, defaults: UserDefaults = .standard) {
        let documents = fileManager.urls(for: .documentDirectory, in: .userDomainMask).first
        self.fileURL = (documents ?? fileManager.temporaryDirectory).appendingPathComponent("purchase_list.json")
        self.defaults = defaults

        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        self.encoder = encoder

        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        self.decoder = decoder

        load()
    }

    /// 仕入れリストに追加する。SKU枝番はここで採番して焼き込む(追加順・追加日基準)。
    func add(_ item: PurchaseListItem) {
        var item = item
        item.skuSequenceDate = SkuGenerator.dateString(from: item.addedAt)
        item.skuSequence = nextSequence(for: item.addedAt)
        items.insert(item, at: 0)
        save()
        // 検索タブ・商品タブ一括追加・仕入れフォームの3経路すべてがここを通るため、
        // レビュー依頼の利用バー計測はここ1箇所で行う。
        ReviewPromptController.shared.recordPurchaseListAdd()
        Analytics.shared.capture(.purchaseListAdded)
    }

    /// 旧データ(採番導入前に追加された項目)にSKU枝番が無い場合に遅延採番する。
    /// 採番日は「採番した日」(=このメソッドを呼んだ日。仕様上、追加日が既に失われているため)。
    /// 採番済みなら何もしない(冪等)。
    @discardableResult
    func assignSkuSequenceIfNeeded(id: UUID, now: Date = Date()) -> PurchaseListItem? {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return nil }
        if items[index].skuSequence != nil {
            return items[index]
        }
        items[index].skuSequenceDate = SkuGenerator.dateString(from: now)
        items[index].skuSequence = nextSequence(for: now)
        save()
        return items[index]
    }

    /// 対象日(yyyyMMdd)の仕入れリスト実データにおけるSKU枝番の最大値(無ければ0)。
    /// UserDefaultsのカウンタとは独立に、実際にitemsへ焼き込まれた枝番から求める。
    private func dataMaxSequence(for today: String) -> Int {
        items
            .filter { $0.skuSequenceDate == today }
            .compactMap { $0.skuSequence }
            .max() ?? 0
    }

    /// UserDefaultsの「最終日付・最終連番」と実データの最大値のうち大きい方を、
    /// 対象日における「現在までに使われた枝番」として返す。
    /// アプリ再インストール等でUserDefaultsのカウンタが消えても、仕入れリストの実データが
    /// 残っている限りは実データ側の最大値が基準になるため、既発行の枝番と衝突する番号が
    /// 再発行されることはない。
    private func effectiveLastSequence(for today: String) -> Int {
        let lastDate = defaults.string(forKey: SequenceKeys.lastDate)
        let storedForToday = (lastDate == today) ? defaults.integer(forKey: SequenceKeys.lastSequence) : 0
        return max(storedForToday, dataMaxSequence(for: today))
    }

    /// SKU枝番の日次連番を進めて返す(追加順=単調増加。削除しても詰めない)。
    private func nextSequence(for date: Date) -> Int {
        let today = SkuGenerator.dateString(from: date)
        let effectiveLast = effectiveLastSequence(for: today)
        let sequence = SkuGenerator.nextSequence(
            lastDateString: today,
            lastSequence: effectiveLast,
            todayString: today
        )
        defaults.set(today, forKey: SequenceKeys.lastDate)
        defaults.set(sequence, forKey: SequenceKeys.lastSequence)
        return sequence
    }

    /// 実際には連番を進めず「次に採番される番号」だけを返す(仕入れフォームの新規追加時、
    /// まだ仕入れリストへ登録していない段階でSKUプレビューを表示するために使う)。
    /// キャンセルされた場合でも連番を消費しない(defaultsは書き換えない)。
    func peekNextSequence(for date: Date = Date()) -> Int {
        let today = SkuGenerator.dateString(from: date)
        let effectiveLast = effectiveLastSequence(for: today)
        return SkuGenerator.nextSequence(
            lastDateString: today,
            lastSequence: effectiveLast,
            todayString: today
        )
    }

    /// スワイプ削除(ForEach.onDelete)用。
    func remove(atOffsets offsets: IndexSet) {
        items.remove(atOffsets: offsets)
        save()
    }

    /// 仕入れタブの選択モードでの一括削除用。
    func remove(ids: Set<UUID>) {
        guard !ids.isEmpty else { return }
        items.removeAll { ids.contains($0.id) }
        save()
    }

    /// 仕入れタブの選択モードでの一括コンディション変更用。
    func updateCondition(ids: Set<UUID>, condition: ListingConditionType) {
        guard !ids.isEmpty else { return }
        var changed = false
        for index in items.indices where ids.contains(items[index].id) {
            items[index].condition = condition
            changed = true
        }
        if changed {
            save()
        }
    }

    /// 仕入れフォーム(PurchaseFormView)での編集保存用。コンディション・価格・数量・
    /// コンディション説明文・SKUに加え、FBA利用・仕入れ価格・発送費用・配送料・仕入れ日・仕入先・メモを
    /// まとめて上書きする(新規追加時はadd(_:)を使う)。
    /// 追加分の引数は既定nilのため、旧来どおり出品内容のみ渡す呼び出しでも動作する。
    /// ただし`prices`だけは他の引数と違い、nilなら上書きせず保存値を残す
    /// (価格を取り直していない保存で、保存済みの価格一式を消さないため)。
    func update(
        id: UUID,
        condition: ListingConditionType,
        price: Int?,
        quantity: Int,
        conditionNote: String,
        sku: String,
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
        prices: PriceSnapshot? = nil
    ) {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        items[index].condition = condition
        items[index].price = price
        items[index].quantity = quantity
        items[index].conditionNote = conditionNote
        items[index].sku = sku
        items[index].useFba = useFba
        items[index].dgHazmat = dgHazmat
        items[index].dgHazmatConfirmed = dgHazmatConfirmed
        items[index].dgBatteries = dgBatteries
        items[index].dgBatteriesIncluded = dgBatteriesIncluded
        items[index].dgCellComposition = dgCellComposition
        items[index].dgBatteryInput = dgBatteryInput
        items[index].purchasePrice = purchasePrice
        items[index].shippingCost = shippingCost
        items[index].shippingIncome = shippingIncome
        items[index].purchaseDate = purchaseDate
        items[index].supplier = supplier
        items[index].memo = memo
        if let prices {
            items[index].offersResult = prices.offers
            items[index].landedPrices = prices.landedPrices
            items[index].plainPrices = prices.plainPrices
            items[index].sellerCounts = prices.sellerCounts
        }
        save()
    }

    /// 出品受理(ACCEPTED)時に呼ぶ。該当項目に出品済みマークとSKUを付ける。
    func markListed(id: UUID, sku: String) {
        guard let index = items.firstIndex(where: { $0.id == id }) else { return }
        items[index].isListed = true
        items[index].listedSku = sku
        items[index].listedAt = Date()
        save()
    }

    /// 同一ASINの未出品の項目があるか(追加ボタンの「追加済み」表示に使う)。出品済みだけならもう一度追加できる。
    func containsUnlisted(asin: String) -> Bool {
        items.contains { $0.asin == asin && !$0.isListed }
    }

    private func load() {
        guard let data = try? Data(contentsOf: fileURL) else { return }
        if let decoded = try? decoder.decode([PurchaseListItem].self, from: data) {
            items = decoded
        }
    }

    private func save() {
        guard let data = try? encoder.encode(items) else { return }
        try? data.write(to: fileURL, options: .atomic)
    }
}
