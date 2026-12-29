import Foundation

/// 価格推移グラフを取りに行く前の待ち時間の判定。
///
/// Amazon連携済みの検索はKeepaトークンを消費しないためスキャンの間隔が短いが、グラフは
/// 新商品1件につき共有のKeepaトークンを1個消費する。高速な連続スキャンで商品ごとに取得すると
/// トークンが数分で枯れるため、その場合に限り「手を止めて見ている商品」だけ取得する。
/// Foundationだけに依存させ、単体でテストできるようにしている(ios/tests)。
enum GraphFetchPolicy {
    /// 前のスキャン開始からこの秒数未満で次をスキャンしたら「連続スキャン」とみなす。
    static let rapidScanInterval: TimeInterval = 7
    /// 連続スキャン中に、取得の前に置く待ち時間(秒)。
    static let rapidScanDelay: TimeInterval = 7

    /// nil(アプリ起動後の最初のスキャン)と負の値は連続スキャンとみなさない。
    static func isRapidScan(secondsSincePreviousScan: TimeInterval?) -> Bool {
        guard let seconds = secondsSincePreviousScan else { return false }
        return seconds >= 0 && seconds < rapidScanInterval
    }

    /// 取得の前に待つ秒数(0なら即時)。
    /// 待つのは共有トークンを使う連携済みの利用者の連続スキャンだけ。未連携はグラフが検索に
    /// 同梱されて追加消費が無く、自前キーは本人の枠を使い、再読み込みは本人が求めた操作のため待たない。
    static func delaySeconds(isLinked: Bool, usesOwnKeepaKey: Bool, isRapidScan: Bool, isRetry: Bool) -> TimeInterval {
        guard isLinked, !usesOwnKeepaKey, isRapidScan, !isRetry else { return 0 }
        return rapidScanDelay
    }
}
