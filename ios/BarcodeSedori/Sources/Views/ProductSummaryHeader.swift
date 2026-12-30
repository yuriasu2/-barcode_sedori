import SwiftUI

/// 商品のサムネイル・タイトルと、JAN/ランク/参考価格/日付をまとめて出す部品。
/// 商品詳細画面と仕入れ内容画面で見た目を揃えるため、両方からこれを使う
/// (別々に書くと片方だけ直し忘れてズレるため)。
/// 組みは検索タブの結果カード(LatestResultCardView)に合わせ、箱では囲まない。
///
/// 日付は画面によってラベルが変わる(商品詳細は「検索日」、仕入れ内容は「仕入れ日」)ので、
/// ラベルと値を引数で受け取る。タイトル右のバッジも画面で中身が違うため呼び出し側が渡す。
///
/// **Listの中で使うときの注意**: 端まで使うため `.listRowInsets(EdgeInsets())` を付けること。
struct ProductSummaryHeader<Badge: View>: View {
    let imageUrl: String?
    let title: String?
    /// JAN欄に出す値。呼び出し側で `isbn13 ?? スキャンコード` を解決して渡す。
    let jan: String?
    /// JANが無い商品を見分けられるように、そのときだけJANの代わりに出す。
    let asin: String?
    let salesRank: Int?
    /// 定価(税込・円)。「参考価格」欄に出す。
    let listPrice: Int?
    /// 日付のラベル。「検索日」または「仕入れ日」。
    let dateLabel: String
    let date: Date?
    /// タイトル右端に置く出品制限バッジ。出さないときは空にする。
    @ViewBuilder let badge: () -> Badge

    @Environment(\.dynamicTypeSize) private var dynamicTypeSize

    var body: some View {
        HStack(alignment: .top, spacing: 12) {
            productImage

            VStack(alignment: .leading, spacing: 6) {
                HStack(alignment: .top, spacing: 6) {
                    Text(title ?? "(タイトル不明)")
                        .font(.subheadline)
                        .fontWeight(.medium)
                        .lineLimit(2)
                        .frame(maxWidth: .infinity, alignment: .leading)

                    badge()
                        .fixedSize()
                }

                infoRows
            }
        }
        // 右端の数字が画面の縁に付かないよう、右だけ少し空ける。
        .padding(.trailing, 8)
    }

    /// 商品画像。URLが無い/読み込み失敗時はプレースホルダ
    /// (URLなしでAsyncImageを使うとempty phaseでスピナーが回り続けるため先に分岐する)。
    @ViewBuilder
    private var productImage: some View {
        if let url = imageUrl.flatMap(URL.init(string:)) {
            AsyncImage(url: url) { phase in
                switch phase {
                case .success(let image):
                    image.resizable().aspectRatio(contentMode: .fit)
                case .failure:
                    Image(systemName: "photo")
                        .resizable()
                        .aspectRatio(contentMode: .fit)
                        .foregroundColor(.secondary)
                case .empty:
                    ProgressView()
                @unknown default:
                    Color.clear
                }
            }
            .frame(width: 80, height: 80)
            .background(Color(.secondarySystemBackground))
            .cornerRadius(8)
        } else {
            Image(systemName: "photo")
                .resizable()
                .aspectRatio(contentMode: .fit)
                .foregroundColor(.secondary)
                .padding(20)
                .frame(width: 80, height: 80)
                .background(Color(.secondarySystemBackground))
                .cornerRadius(8)
        }
    }

    /// 情報欄。2行×2列を基本にし、横に入りきらないと値が「¥2…」のように切れるため、
    /// 余白と文字を詰めた2列 → 1列4行の順に切り替える。
    private var infoRows: some View {
        ViewThatFits(in: .horizontal) {
            twoColumnRows
            // 画面表示の「拡大」(幅320pt)用。全体が拡大されるので、小さくしても見た目はふだんと同じくらいになる。
            // 文字サイズを大きくしている人には、小さい文字にせず1列4行で見せる。
            if dynamicTypeSize <= .large {
                compactTwoColumnRows
            }
            singleColumnRows
        }
        .font(.caption)
    }

    /// 左列は中身の自然幅、右列は残り幅いっぱいに広げる。
    private var twoColumnRows: some View {
        // 線の左右の余白は、幅375ptの端末でも2列のまま収まる値にしている。
        HStack(alignment: .top, spacing: 5) {
            // 左列はGridにして、行の長さが違っても値の右端が揃うようにする。
            Grid(horizontalSpacing: 4, verticalSpacing: 3) {
                GridRow {
                    infoLabel(codeLabel)
                        .gridColumnAlignment(.leading)
                    infoValue(codeValue)
                        .gridColumnAlignment(.trailing)
                }
                GridRow {
                    infoLabel("ランク")
                    infoValue(rankText)
                }
            }
            .fixedSize(horizontal: true, vertical: false)

            columnDivider

            trailingColumn
        }
        // 区切り線が文字2行分の高さで止まるようにする(無いと上下に伸びる)。
        .fixedSize(horizontal: false, vertical: true)
    }

    /// 余白を最小まで詰め、文字を少し小さくした2列。
    private var compactTwoColumnRows: some View {
        HStack(alignment: .top, spacing: 3) {
            // Gridだと「ランク」の幅までJANの値が右へ押されるため、行ごとに詰めた幅に合わせる。
            compactLeadingRows
                .fixedSize()
                .hidden()
                .overlay(compactLeadingRows)

            columnDivider

            trailingColumn
        }
        // 幅320ptの仕入れ内容(「仕入れ日」が「検索日」より長い)にちょうど収まる大きさ。
        .font(.system(size: 10))
        .fixedSize(horizontal: false, vertical: true)
        // 右端の余白を8→4に減らし、その分を文字に使う。
        .padding(.trailing, -4)
    }

    private var compactLeadingRows: some View {
        VStack(spacing: 3) {
            trailingRow(label: codeLabel, value: codeValue)
            trailingRow(label: "ランク", value: rankText)
        }
    }

    /// 左右の列の区切り線。
    private var columnDivider: some View {
        Rectangle()
            .fill(Color(.systemGray3))
            .frame(width: 1)
    }

    private var trailingColumn: some View {
        VStack(spacing: 3) {
            trailingRow(label: "参考価格", value: listPriceText)
            trailingRow(label: dateLabel, value: dateText)
        }
        .frame(maxWidth: .infinity)
    }

    private var singleColumnRows: some View {
        VStack(spacing: 3) {
            trailingRow(label: codeLabel, value: codeValue)
            trailingRow(label: "ランク", value: rankText)
            trailingRow(label: "参考価格", value: listPriceText)
            trailingRow(label: dateLabel, value: dateText)
        }
        // 高さを2行分に抑えられると、横に余裕があっても値の文字が縮むため、必要な高さを確保する。
        .fixedSize(horizontal: false, vertical: true)
    }

    private func trailingRow(label: String, value: String) -> some View {
        // 間隔はSpacerだけで取る(HStackのspacingだとSpacerの両側に付いて2倍空く)。
        HStack(spacing: 0) {
            infoLabel(label)
            Spacer(minLength: 4)
            infoValue(value)
        }
    }

    private func infoLabel(_ text: String) -> some View {
        Text(text)
            .foregroundColor(.secondary)
            .lineLimit(1)
            // 幅が足りないときはラベルを残し、値の方を縮める。
            .fixedSize()
    }

    private func infoValue(_ text: String) -> some View {
        Text(text)
            .fontWeight(.semibold)
            .foregroundColor(.primary)
            .monospacedDigit()
            .lineLimit(1)
            .minimumScaleFactor(0.7)
    }

    private var hasJan: Bool {
        !(jan ?? "").isEmpty
    }

    private var codeLabel: String {
        hasJan ? "JAN" : "ASIN"
    }

    private var codeValue: String {
        (hasJan ? jan : asin) ?? "-"
    }

    private var rankText: String {
        salesRank.map { "\(ProductSummaryFormat.groupedNumber($0))位" } ?? "圏外"
    }

    private var listPriceText: String {
        listPrice.map { "¥\(ProductSummaryFormat.groupedNumber($0))" } ?? "-"
    }

    private var dateText: String {
        guard let date else { return "-" }
        return ProductSummaryFormat.date.string(from: date)
    }
}

/// ヘッダーの値の書式。ジェネリック型はstatic保存プロパティを持てないため外に置く。
private enum ProductSummaryFormat {
    /// 日付の表示用(例: "2025/6/17")。
    static let date: DateFormatter = {
        let formatter = DateFormatter()
        formatter.locale = Locale(identifier: "ja_JP")
        formatter.dateFormat = "yyyy/M/d"
        return formatter
    }()

    /// 数値の3桁区切り用(ランク・参考価格)。
    private static let groupedNumberFormatter: NumberFormatter = {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        return formatter
    }()

    static func groupedNumber(_ value: Int) -> String {
        groupedNumberFormatter.string(from: NSNumber(value: value)) ?? "\(value)"
    }
}
