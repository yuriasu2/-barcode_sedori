import SwiftUI

@MainActor
final class ProductDetailViewModel: ObservableObject {
    @Published var offers: OffersResult?
    /// 出品制限あり(出品許可申請が必要)。trueのときだけヘッダーに警告バッジを出す。
    @Published private(set) var isListingRestricted: Bool
    /// 確認が済んだか。失敗・キャンセルでは立てず、次に表示されたときにもう一度試す。
    private var hasCheckedRestriction: Bool

    let asin: String

    /// 検索タブ・商品タブ(履歴)のどちらから開いても、取得済みのOffersResultのみで描画する。
    /// 検索時に/api/searchへ同梱されたオファーが手元にあるため、別リクエストでの再取得はしない
    /// (旧第2段階/api/offersエンドポイントは撤去済み。無駄なAmazonへのリクエストと待ち時間を無くす)。
    init(asin: String, cachedOffers: OffersResult?, isListingRestricted: Bool) {
        self.asin = asin
        self.offers = cachedOffers
        self.isListingRestricted = isListingRestricted
        self.hasCheckedRestriction = isListingRestricted
    }

    /// 出品制限を確認する。実行条件と問い合わせるコンディションは
    /// SearchTabViewModel.startListingRestrictionCheckと同じにする。
    func checkListingRestrictionIfNeeded() async {
        guard !hasCheckedRestriction,
              EntitlementStore.shared.isPro,
              SettingsStore.shared.isListingReady else { return }
        let condition = SettingsStore.shared.lastListingCondition ?? .newNew
        do {
            let result = try await APIClient.shared.listingsRestrictions(
                asin: asin,
                condition: condition.rawValue
            )
            isListingRestricted = result.restricted
            hasCheckedRestriction = true
        } catch {
            // 失敗したときは「制限あり」と誤表示しない(バッジを出さない)。
        }
    }
}

/// 商品詳細画面。検索画面の結果表示と同じく、余白と箱の無い構成
/// (画像+タイトル・情報欄 → 新品/中古パネル → リンクボタン → グラフ)で表示する。
/// リンクボタンは9種すべてをオファーカードの下に置く(ユーザー指示 2026-08-08。
/// 2026-08-02の「置かない」から変更)。仕入れボタンもこの中に含むため、
/// 専用の「仕入れリストに追加」ボタンは置かない。
struct ProductDetailView: View {
    @StateObject private var viewModel: ProductDetailViewModel
    /// ASIN。JANの無い商品でも識別できるよう、ヘッダーのJANの代わりに出す。
    let asin: String?
    let title: String?
    /// 商品画像URL(検索結果/履歴の保存値)。無ければプレースホルダを出す。
    let imageUrl: String?
    /// ヘッダーの「JAN」欄に表示する値(isbn13 ?? スキャンコード)。
    let janCode: String?
    /// ランキング(salesRank)。ヘッダーの「ランク」欄に表示する。
    let salesRank: Int?
    /// 定価(税込・円)。「定価」欄に表示する(メーカー希望小売価格)。
    let listPrice: Int?
    /// 発売日(ISO日付文字列、例:"2019-05-30")。ヘッダーの「発売日」欄に出し、仕入れ下書きとリンク生成にも渡す。
    let releaseDate: String?
    /// ブランド名。ヘッダーの「ブランド」欄に出し、仕入れ下書きにも渡す。
    let brand: String?
    /// /api/searchの簡易価格(新品/中古の最安値)。オファー未取得時のパネル仮表示に使う。
    let prices: SearchPrices?
    /// 検索日(履歴の`scannedAt`)。ヘッダーの「検索日」欄に出す。
    let scannedAt: Date?
    /// オファー一覧が無いとき(Keepa経路)に出品者数を出すためのフォールバック値。
    /// 検索画面のSearchTabViewModel.newSellerCount/usedSellerCountと同じ解決順にする。
    let sellerCounts: ProfitInputs.ConditionCounts?

    @ObservedObject private var entitlements = EntitlementStore.shared
    @ObservedObject private var purchaseList = PurchaseListStore.shared
    /// 「仕入れリストへ追加」タップで開く仕入れフォーム(新規追加モード)の下書き。
    /// 保存(緑チェック)されるまでPurchaseListStoreへは登録しない。
    @State private var purchaseFormDraft: PurchaseListItem?
    /// 非Proが「仕入れリストへ追加」(鍵バッジ付き)をタップしたときに表示するペイウォール。
    @State private var showPaywall = false
    /// リンクボタンから開くアプリ内ブラウザ(SafariView)の対象。
    @State private var browserTarget: BrowserTarget?
    /// グラフの期間切替(検索画面と同じセグメント)。
    @State private var selectedGraphRange: GraphRange = .threeMonths

    /// オファー・グラフは取り直さない。出品制限の確認だけ行う。
    init(
        asin: String,
        title: String?,
        imageUrl: String?,
        cachedOffers: OffersResult?,
        janCode: String?,
        salesRank: Int?,
        listPrice: Int?,
        releaseDate: String?,
        brand: String?,
        prices: SearchPrices?,
        scannedAt: Date?,
        sellerCounts: ProfitInputs.ConditionCounts?,
        isListingRestricted: Bool
    ) {
        _viewModel = StateObject(wrappedValue: ProductDetailViewModel(
            asin: asin,
            cachedOffers: cachedOffers,
            isListingRestricted: isListingRestricted
        ))
        self.asin = asin
        self.title = title
        self.imageUrl = imageUrl
        self.janCode = janCode
        self.salesRank = salesRank
        self.listPrice = listPrice
        self.releaseDate = releaseDate
        self.brand = brand
        self.prices = prices
        self.scannedAt = scannedAt
        self.sellerCounts = sellerCounts
    }

    var body: some View {
        ScrollView {
            // 検索タブと同じく要素間の余白は0にする。
            VStack(alignment: .leading, spacing: 0) {
                ProductSummaryHeader(
                    imageUrl: imageUrl,
                    title: title,
                    jan: janCode,
                    asin: asin,
                    salesRank: salesRank,
                    listPrice: listPrice,
                    releaseDate: releaseDate,
                    brand: brand,
                    dateLabel: "検索日",
                    date: scannedAt
                ) {
                    if viewModel.isListingRestricted {
                        ListingRestrictedBadge()
                    }
                }
                OffersPanelsRow(
                    offers: viewModel.offers,
                    simpleNew: prices?.new,
                    simpleUsed: prices?.used,
                    sellerCounts: sellerCounts
                )
                linkButtons
                    // パネルの影との重なりと、押し間違いを避けるための余白。
                    .padding(.vertical, 8)
                graphSection
            }
        }
        // ProductsTabViewの固定広告は遷移先のNavigationViewでは安全領域として
        // 反映されないことがあるため、無料ユーザーの詳細画面にも広告分の余白を確保する。
        .safeAreaInset(edge: .bottom, spacing: 0) {
            if !entitlements.isPro {
                Color.clear
                    .frame(maxWidth: .infinity)
                    .frame(height: 50)
                    .accessibilityHidden(true)
            }
        }
        .navigationTitle("商品詳細")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(item: $purchaseFormDraft) { draft in
            NavigationView {
                PurchaseFormView(mode: .add(draft: draft))
            }
        }
        .sheet(isPresented: $showPaywall) {
            PaywallView()
        }
        .sheet(item: $browserTarget) { target in
            SafariView(url: target.url)
        }
        .task {
            await viewModel.checkListingRestrictionIfNeeded()
        }
    }

    // MARK: - リンクボタン

    /// オファーカードの下に置くリンクボタン列。商品詳細では設定に関わらず9種すべて出す
    /// (スキャン中はよく使うものだけ、じっくり見る詳細では全部、という使い分け)。
    /// 仕入れボタンもこの中に含まれるため、専用の「仕入れリストに追加」ボタンは置かない。
    @ViewBuilder
    private var linkButtons: some View {
        ResultCardActionButtons(
            result: searchResultForLinks,
            kinds: LinkButtonKind.allCases,
            isPro: entitlements.isPro,
            isInPurchaseList: isInPurchaseList,
            onAddToPurchaseList: { purchaseFormDraft = makePurchaseDraft() },
            onLockedPurchaseTap: {
                ReviewPromptController.shared.recordNegativeEvent()
                Analytics.shared.capture(.paywallShown(trigger: .purchaseListLock))
                showPaywall = true
            },
            onOpenLink: { url in browserTarget = BrowserTarget(url: url) }
        )
    }

    /// リンクボタンの「仕入れ」から開く仕入れフォームの下書き。
    /// 旧「仕入れリストに追加」ボタンが作っていたものと同じ内容
    /// (まだ仕入れリストへは登録せず、保存=緑チェックで初めてPurchaseListStoreへ入る)。
    private func makePurchaseDraft() -> PurchaseListItem {
        PurchaseListItem(
            asin: viewModel.asin,
            title: title,
            imageUrl: imageUrl,
            scannedCode: janCode,
            isbn13: nil,
            salesRank: salesRank,
            listPrice: listPrice,
            releaseDate: releaseDate,
            offersResult: viewModel.offers,
            plainPrices: prices.map { LandedPrices(new: $0.new, used: $0.used) },
            sellerCounts: sellerCounts,
            brand: brand
        )
    }

    /// リンクボタンへ渡すSearchResult。商品詳細は個別のフィールドしか持たないため、
    /// リンク生成に必要な項目だけを詰めて組み立てる。
    /// `modelNumber`は商品詳細が保持していないためnil固定で、その場合リンクは
    /// タイトル検索へフォールバックする(ResultCardActionButtons.searchKeywordの仕様どおり)。
    private var searchResultForLinks: SearchResult {
        SearchResult(
            codeType: .isbn,
            asin: viewModel.asin,
            title: title,
            isbn13: nil,
            imageUrl: imageUrl,
            salesRank: salesRank,
            releaseDate: releaseDate,
            modelNumber: nil,
            prices: prices,
            source: nil,
            offers: viewModel.offers,
            profitInputs: nil,
            quota: nil,
            keepaDebug: nil,
            brand: brand
        )
    }

    private var isInPurchaseList: Bool {
        purchaseList.contains(asin: viewModel.asin)
    }

    // MARK: - 価格推移グラフ

    /// 価格推移グラフ。検索時に取得したセッション内キャッシュがあるときだけ、
    /// 検索画面と同じチャート(+凡例+期間切替)をそのまま表示する。
    /// キャッシュが無い場合は再取得せず案内のみ出す(Keepaトークンを追加消費しないため)。
    @ViewBuilder
    private var graphSection: some View {
        if PriceHistoryChartView.cachedData(for: viewModel.asin) != nil
            || GraphArchive.hasData(for: viewModel.asin) {
            VStack(spacing: 6) {
                // キャッシュ済みのためPriceHistoryChartViewは通信せず即描画される。
                // チャート本体・凡例(メイン/出品者数とも)はPriceHistoryChartView側で描画する。
                // 履歴からの表示ではサーバーへ取りに行かない(トークン・無料枠を消費させない)。
                PriceHistoryChartView(asin: viewModel.asin, range: selectedGraphRange, allowsRemoteFetch: false)
                graphRangeSegment
            }
        } else {
            Text("グラフは検索時に取得してないため表示できません。")
                .font(.footnote)
                .foregroundColor(.secondary)
                .frame(maxWidth: .infinity, alignment: .center)
                .padding(.vertical, 16)
        }
    }

    /// グラフ直下の期間切替セグメント(検索画面と同じ)。期間切替はキャッシュ済みデータの
    /// フィルタのみで通信は発生しない。
    private var graphRangeSegment: some View {
        HStack(spacing: 0) {
            ForEach(GraphRange.allCases) { range in
                let isSelected = selectedGraphRange == range
                Button {
                    selectedGraphRange = range
                } label: {
                    Text(range.label)
                        .font(.caption)
                        .fontWeight(.semibold)
                        .frame(maxWidth: .infinity)
                        .padding(.vertical, 8)
                        .foregroundColor(isSelected ? .white : .accentColor)
                        .background(isSelected ? Color.accentColor : Color.clear)
                }
                .buttonStyle(.plain)
            }
        }
        .background(Color(.secondarySystemBackground))
        .clipShape(RoundedRectangle(cornerRadius: 8))
        .overlay(
            RoundedRectangle(cornerRadius: 8)
                .stroke(Color.accentColor, lineWidth: 1)
        )
    }
}
