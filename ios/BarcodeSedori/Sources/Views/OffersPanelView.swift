import SwiftUI

// MARK: - オファーパネル(新品/中古の価格一覧カード)
//
// 元は SearchTabView.swift 内の private struct だったが、商品詳細画面(ProductDetailView)でも
// 検索画面と同じ見た目のパネルを使うため共有部品として切り出した。挙動・見た目は変えていない。

struct OffersPanelView: View {
    let title: String
    let color: Color
    let offers: [Offer]
    let isLoading: Bool
    /// フリーミアム: 無料&Keepa経路でオファーがPro限定ロック中か。trueなら実データを出さず
    /// ぼかしダミー+鍵を表示する(簡易価格は表示する)。
    let isLocked: Bool
    /// /api/search応答の簡易価格。オファー一覧(SP-API経路のみ)が無い/取得0件のときの
    /// 仮表示にのみ使う。オファーが取得できたら下のオファー一覧で上書きする。
    let simplePrice: Int?
    /// 簡易価格行のラベル("新品"/"中古")。
    let simpleLabel: String
    /// 送料が実データで返る経路か(SP-API経路のみtrue)。送料0を「送料無料」と表示してよいかの判定に使う。
    let isShippingKnown: Bool
    /// 見出し帯の右端に出す粗利(検索タブのみ)。
    var grossProfit: GrossProfit? = nil
    /// 選択中の行(sortedByLanded()の並びでの位置)。
    var selectedIndex: Int? = nil
    /// 指定したときだけオファーの行を選べるようにする(検索タブのみ)。
    var onSelectOffer: ((Int) -> Void)? = nil

    /// ロック時に表示するぼかしダミーのオファー行(コンディション, ダミー価格)。実データではない。
    private static let dummyOffers: [(String, String)] = [
        ("新品", "¥1,480"),
        ("非常に良い", "¥1,280"),
        ("良い", "¥980"),
    ]

    /// オファー一覧をカード内に収める最大行数。これを超える分はパネル内スクロールで見せる。
    private static let maxVisibleRows = 4
    /// 1行あたりの高さ。行間は空けず、この高さで固定して4行ちょうどで切れるようにする。
    /// 文字サイズの設定に合わせて伸びる。
    @ScaledMetric(relativeTo: .caption) private var rowHeight: CGFloat = 19
    /// 行を選べる場合の1行の高さ。指で押しやすくする。行間は空けない(この高さがそのまま送り幅)。
    private static let selectableRowHeight: CGFloat = 28

    /// 表示順に並べたオファー。
    private var sortedOffers: [Offer] {
        offers.sortedByLanded()
    }

    /// 行を選べる状態のオファー一覧を出しているか。
    private var showsSelectableRows: Bool {
        onSelectOffer != nil && !isLocked && !offers.isEmpty
    }

    /// オファーがカード内に収まりきらず、スクロールしないと続きが見えない状態か。
    /// 収まりきる場合に矢印を出すと「まだ下がある」と誤認させるため、超過時のみ表示する。
    private var hasMoreOffers: Bool {
        !isLocked && sortedOffers.count > Self.maxVisibleRows
    }

    /// オファー取得前の仮表示に使う簡易価格行。
    @ViewBuilder
    private var simplePriceRow: some View {
        if let simplePrice {
            HStack(spacing: 4) {
                Text(simpleLabel)
                    .font(.caption)
                    .fontWeight(.bold)
                    .foregroundColor(.white)
                Text("¥\(simplePrice)")
                    .font(.subheadline)
                    .fontWeight(.bold)
                    .foregroundColor(.white)
                    .monospacedDigit()
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
        }
    }

    /// ロック時のぼかしダミーオファー + 案内文(タップ処理は呼び出し側がパネルに付ける)。
    private var lockedOffersTeaser: some View {
        ZStack {
            VStack(alignment: .leading, spacing: 4) {
                ForEach(0..<Self.dummyOffers.count, id: \.self) { i in
                    HStack(spacing: 4) {
                        Text(Self.dummyOffers[i].0)
                            .font(.caption2)
                            .foregroundColor(.white)
                        Text(Self.dummyOffers[i].1)
                            .font(.caption)
                            .fontWeight(.bold)
                            .foregroundColor(.white)
                            .monospacedDigit()
                            .frame(maxWidth: .infinity, alignment: .trailing)
                    }
                }
            }
            .blur(radius: 4)
            .accessibilityHidden(true)

            // 鍵アイコンは置かない(文言だけで「連携すると見られる」ことは伝わり、鍵は有料機能と誤解されやすいため)。
            VStack(spacing: 2) {
                Text("価格一覧はAmazon連携で表示")
                    .font(.caption2)
                    .fontWeight(.bold)
                    .foregroundColor(.white)
                    .multilineTextAlignment(.center)
                    .fixedSize(horizontal: false, vertical: true)
                    .padding(.horizontal, 4)
            }
        }
    }

    /// 見出し帯の中身。粗利があれば右端に並べる。
    @ViewBuilder
    private var header: some View {
        if let grossProfit {
            VStack(alignment: .trailing, spacing: 2) {
                HStack(spacing: 4) {
                    // 幅が足りないときに縮めるのは粗利側だけにする。
                    Text(title)
                        .lineLimit(1)
                        .fixedSize(horizontal: true, vertical: false)
                    Text(grossProfit.displayText)
                        .monospacedDigit()
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                }
                .font(.caption.bold())
                if grossProfit.excludesFba {
                    Text("FBA手数料は別")
                        .font(.caption2)
                        .lineLimit(1)
                }
            }
            .foregroundColor(.white)
        } else {
            Text(title)
                .font(.caption)
                .fontWeight(.bold)
                .foregroundColor(.white)
        }
    }

    /// オファー1件の行の中身。
    private func offerRow(_ offer: Offer) -> some View {
        HStack(spacing: 4) {
            // Amazon本体の在庫は「新品(Ama)」と表示して区別する。
            Text(offer.panelConditionLabel)
                .font(.caption2)
                .foregroundColor(.white)
                .lineLimit(1)
                .fixedSize(horizontal: true, vertical: false)
            HStack(spacing: 1) {
                // カート(Buy Box)を獲得している出品の印。幅が足りなくても
                // 縮むのは金額だけにする。
                if offer.isBuyBox == true {
                    Text("㋕")
                        .font(.caption)
                        .fontWeight(.bold)
                        .foregroundColor(.white)
                        .fixedSize()
                        .accessibilityLabel("カート価格")
                }
                // 価格は送料込み。送料があれば「¥1200(送257)」と内訳を添える。
                Text(offer.panelPriceLabel(shippingKnown: isShippingKnown))
                    .font(.caption)
                    .fontWeight(.bold)
                    .foregroundColor(.white)
                    .monospacedDigit()
                    .lineLimit(1)
                    .minimumScaleFactor(0.7)
            }
            .frame(maxWidth: .infinity, alignment: .trailing)
        }
    }

    /// 選べる行。行全体(余白を含む)がタップに反応し、選択中は白い線で囲む。
    private func selectableRow(_ offer: Offer, index: Int, onSelect: @escaping (Int) -> Void) -> some View {
        let isSelected = index == selectedIndex
        return Button {
            onSelect(index)
        } label: {
            offerRow(offer)
                .padding(.horizontal, 4)
                .frame(height: Self.selectableRowHeight)
                .overlay {
                    // strokeBorderは線を枠の内側に描くため、スクロール枠の端で切れない。
                    if isSelected {
                        RoundedRectangle(cornerRadius: 6)
                            .strokeBorder(Color.white, lineWidth: 1.5)
                    }
                }
                .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            header
                .padding(.horizontal, 8)
                .padding(.vertical, 6)
                .frame(maxWidth: .infinity, alignment: .leading)
                // ヘッダー帯はベタ塗りをやめ、グラデーション背景の上に半透明白を重ねて
                // 本体との区切りを柔らかく見せる。
                .background(Color.white.opacity(0.16))

            VStack(alignment: .leading, spacing: 4) {
                if isLocked {
                    // 無料&Keepa: 簡易価格は見せ、オファー一覧はぼかしダミーでロックする。
                    simplePriceRow
                    lockedOffersTeaser
                } else if !offers.isEmpty {
                    // オファー取得済み(SP-API経路。/api/searchに同梱): 送料込・最安値順・コンディション付きで
                    // 上から並べる。簡易価格はここで上書きされる。
                    // 高さは1行28pt(行を選べる場合)か19pt×件数。4件以下ならその分だけの高さに収まる。
                    // 全件を出すとカードが縦に伸びてしまうため、4件分の高さに収めて中でスクロールさせる
                    // (5件目以降もパネル内スクロールで見られる)。
                    PersistentScrollbarView(maxHeight: CGFloat(min(sortedOffers.count, Self.maxVisibleRows))
                        * (onSelectOffer == nil ? rowHeight : Self.selectableRowHeight)) {
                        VStack(alignment: .leading, spacing: 0) {
                            // 同じ内容の出品はOffer.idが重複するため、並び順の位置で区別する。
                            let rows = sortedOffers
                            ForEach(rows.indices, id: \.self) { index in
                                if let onSelectOffer {
                                    selectableRow(rows[index], index: index, onSelect: onSelectOffer)
                                } else {
                                    offerRow(rows[index])
                                        .frame(height: rowHeight)
                                }
                            }
                        }
                    }
                } else if isLoading {
                    // オファー読込中: 簡易価格を仮表示しつつスピナー(オファー到着で上書き)。
                    // 現在は/api/searchが同期でオファーを返す(ロック時を除く)ため、実質到達しない。
                    simplePriceRow
                    HStack {
                        Spacer()
                        ProgressView()
                            .padding(.vertical, 8)
                        Spacer()
                    }
                } else {
                    // 取得完了だがオファー0件: 簡易価格があれば表示、無ければ空表示。
                    if simplePrice != nil {
                        simplePriceRow
                    } else {
                        Text("オファーがありません")
                            .font(.caption2)
                            .foregroundColor(.white.opacity(0.85))
                    }
                }
            }
            // 選べる行は左右に4ptの内側余白を持つため、その分だけ外側を詰めて文字の幅を保つ。
            .padding(.vertical, 8)
            .padding(.leading, showsSelectableRows ? 4 : 8)
            // スクロールバーは行の右外に描く。選べる行では余白が足りないので、出るときだけ広げる。
            .padding(.trailing, showsSelectableRows ? (hasMoreOffers ? 7 : 4) : 8)
        }
        // 続きがあることを示す▼。カード内側のpaddingではなくカード自体の最下端へ置きたいので、
        // スクロール枠ではなくカード全体にoverlayしている。
        .overlay(alignment: .bottom) {
            if hasMoreOffers {
                Image(systemName: "arrowtriangle.down.fill")
                    .font(.system(size: 9))
                    .foregroundColor(.white)
                    .shadow(color: .black.opacity(0.35), radius: 2, x: 0, y: 0)
                    .padding(.bottom, 2)
                    .allowsHitTesting(false)
            }
        }
        // ベタ塗り(opacity 0.85)から、同系色の斜めグラデーション+淡い色付きシャドウへ。
        // 白文字はそのままなのでライト/ダークどちらのモードでも成立する。
        .background(
            LinearGradient(
                colors: [color, color.darkened(0.18)],
                startPoint: .topLeading,
                endPoint: .bottomTrailing
            )
        )
        .cornerRadius(14)
        .shadow(color: color.opacity(0.35), radius: 8, x: 0, y: 4)
        .frame(maxWidth: .infinity)
        .contentShape(Rectangle())
    }
}

// MARK: - 常に見えるスクロールバー

/// 中身が収まらない間、右外にスクロールバーを出し続ける縦スクロール。
/// 標準のバーは触っていないと消え、常時表示にする手段がSwiftUIに無いため自前で描く
/// (位置を示すだけで、つまんで動かすことはできない)。
private struct PersistentScrollbarView<Content: View>: View {
    let maxHeight: CGFloat
    @ViewBuilder let content: Content

    /// スクロール枠から見た中身の位置と高さ。
    @State private var contentFrame: CGRect = .zero

    private static var barWidth: CGFloat { 3 }
    /// 行の右端とバーの間隔。
    private static var barGap: CGFloat { 2 }
    private static var spaceName: String { "persistentScrollbar" }

    var body: some View {
        ScrollView(.vertical, showsIndicators: false) {
            content
                .background(
                    GeometryReader { proxy in
                        Color.clear.preference(
                            key: ScrollContentFrameKey.self,
                            value: proxy.frame(in: .named(Self.spaceName))
                        )
                    }
                )
        }
        .coordinateSpace(name: Self.spaceName)
        .onPreferenceChange(ScrollContentFrameKey.self) { contentFrame = $0 }
        .frame(maxHeight: maxHeight)
        .overlay {
            GeometryReader { proxy in
                scrollbar(viewport: proxy.size)
            }
            .allowsHitTesting(false)
            .accessibilityHidden(true)
        }
    }

    @ViewBuilder
    private func scrollbar(viewport: CGSize) -> some View {
        let hidden = contentFrame.height - viewport.height
        if viewport.height > 0, hidden > 1 {
            // 件数が多くてもつまみが点にならないよう下限を設ける。
            let thumb = max(20, viewport.height * viewport.height / contentFrame.height)
            // 端で引っ張ったときにバーが枠からはみ出さないよう0〜1に収める。
            let progress = min(max(-contentFrame.minY / hidden, 0), 1)
            ZStack(alignment: .top) {
                Capsule().fill(Color.white.opacity(0.25))
                Capsule().fill(Color.white.opacity(0.9))
                    .frame(height: thumb)
                    .offset(y: (viewport.height - thumb) * progress)
            }
            .frame(width: Self.barWidth, height: viewport.height)
            .offset(x: viewport.width + Self.barGap)
        }
    }
}

private struct ScrollContentFrameKey: PreferenceKey {
    static var defaultValue: CGRect { .zero }
    static func reduce(value: inout CGRect, nextValue: () -> CGRect) {
        let next = nextValue()
        if next != .zero { value = next }
    }
}

// MARK: - 新品・中古の2枚組

/// 保存済みの値から新品・中古のパネルを並べる部品。商品詳細と仕入れ内容で共有する
/// (検索タブはタップ処理と読み込み中の表示が別なので使わない)。
struct OffersPanelsRow: View {
    let offers: OffersResult?
    /// オファーが無いときに出す簡易価格。
    let simpleNew: Int?
    let simpleUsed: Int?
    /// オファー一覧が無いとき(Keepa経路)に出品者数を出すためのフォールバック値。
    let sellerCounts: ProfitInputs.ConditionCounts?

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            OffersPanelView(
                title: panelTitle(
                    base: "新品",
                    // オファー一覧(SP-API経路)→ 保存済みの出品者数(Keepa経路)の順に解決する。
                    // 検索画面と同じ順序。どちらも無ければ人数を出さない(0人と誤表示しない)。
                    sellerCount: offers?.newCount ?? offers?.new?.count ?? sellerCounts?.new
                ),
                color: OffersPanelColors.newBlue,
                offers: offers?.new ?? [],
                isLoading: false,
                // オファー未保存(Keepa経路の検索履歴など)は検索画面と同じロック表示
                // (簡易価格+ぼかしダミー。Amazon連携で見られることの案内を兼ねる)。
                isLocked: offers == nil,
                simplePrice: simpleNew,
                simpleLabel: "新品",
                isShippingKnown: offers?.source == "spapi"
            )

            OffersPanelView(
                title: panelTitle(
                    base: "中古",
                    sellerCount: offers?.usedCount ?? offers?.used?.count ?? sellerCounts?.used
                ),
                color: OffersPanelColors.usedOrange,
                offers: offers?.used ?? [],
                isLoading: false,
                isLocked: offers == nil,
                simplePrice: simpleUsed,
                simpleLabel: "中古",
                isShippingKnown: offers?.source == "spapi"
            )
        }
    }

    /// パネルタイトル。出品者数が取得できていれば併記する。
    private func panelTitle(base: String, sellerCount: Int?) -> String {
        guard let sellerCount else { return base }
        return "\(base)(出品者数\(sellerCount)人)"
    }
}

// MARK: - モダン配色ヘルパー

extension Color {
    /// 明度を下げた色を返す(グラデーションの終端用)。
    /// iOS16対応のためColor.mix(iOS18+)は使わず、HSB分解で明度のみ落とす。
    func darkened(_ amount: CGFloat) -> Color {
        var h: CGFloat = 0, s: CGFloat = 0, b: CGFloat = 0, a: CGFloat = 0
        guard UIColor(self).getHue(&h, saturation: &s, brightness: &b, alpha: &a) else { return self }
        return Color(hue: h, saturation: s, brightness: max(0, b - amount), opacity: a)
    }
}

/// 検索画面・商品詳細で共通の「新品=青」パネル色(#3B82F6)。
enum OffersPanelColors {
    static let newBlue = Color(red: 0.23, green: 0.51, blue: 0.96)
    /// 「中古=オレンジ」パネル色(#F97316)。
    static let usedOrange = Color(red: 0.98, green: 0.45, blue: 0.09)
}
