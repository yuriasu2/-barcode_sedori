import SwiftUI

/// 出品制限あり(出品許可申請が必要)を示す警告バッジ。警告マークの下に「出品制限」を置く。
/// 検索タブの結果カードと、商品詳細・仕入れ内容のヘッダーで同じ見た目にするため部品にする。
struct ListingRestrictedBadge: View {
    var body: some View {
        VStack(spacing: 2) {
            Image(systemName: "exclamationmark.triangle.fill")
                .font(.system(size: 18))
            Text("出品制限")
                .font(.system(size: 10))
                .fontWeight(.bold)
        }
        .foregroundColor(.orange)
        // 発火時の緑の縁取りに文字が接触しないよう右に少し逃がす。
        .padding(.trailing, 4)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("出品制限あり。出品許可申請が必要です")
    }
}
