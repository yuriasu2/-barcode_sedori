import Foundation

/// 無料枠ユニットモデル(Phase B)。サーバー(/api/search, /api/graph-data, /api/quota)が
/// 管理する1日あたりのユニット残量をミラーし、UIの即時判定(通信を待たずにゲートを出す)に使う。
/// 実際の消費可否・上限判定はサーバー側が最終的な真実であり、このストアはあくまで楽観的な
/// ローカルミラー。サーバー応答が来るたびに `apply(_:)` で是正する。
///
/// 日付境界はデバイスのローカルタイムゾーン基準(既存の `todayString()` 方式を踏襲)。
/// サーバーはUTC基準のため深夜前後でズレることがあるが、次のサーバー応答(apply)で
/// 常に是正されるため許容する。
@MainActor
final class ScanQuotaStore: ObservableObject {
    static let shared = ScanQuotaStore()

    /// 無料プランの1日あたり基礎ユニット数の既定値。
    /// サーバー側はKVでこの値を変更できる(quota-limits)ため、実際に文言へ出す値は
    /// `baseDailyUnitsToday` を使うこと。ここはサーバー値が未取得のときのフォールバック。
    static let baseDailyUnits = 5
    /// 無料プランでOCR検索を試せる1日上限(お試し枠、ユニットとは別枠)。
    /// 数えるのは商品が見つかったときだけ(`shouldCountOcrUse`)。
    static let freeOcrDailyLimit = 1

    private enum Keys {
        static let date = "scanQuota.date"   // "yyyy-MM-dd"
        static let unitsRemaining = "scanQuota.unitsRemaining"
        static let baseRemaining = "scanQuota.baseRemaining"
        static let adAvailable = "scanQuota.adAvailable"
        static let capReached = "scanQuota.capReached"
        static let ocrDate = "scanQuota.ocrDate"
        static let ocrCount = "scanQuota.ocrCount"
        // 日付をまたいでも保持する(次回起動直後、/api/quota応答が届く前でも
        // 前回のサーバー値で文言を出せるようにするため)。
        static let baseDailyUnitsFromServer = "scanQuota.baseDailyUnitsFromServer"
    }

    private let defaults: UserDefaults

    /// 本日の残ユニット数(検索・グラフ取得ミス時に消費される)。
    @Published private(set) var unitsRemaining: Int
    /// 本日の基礎枠残数(広告等での加算前の素の残量。表示用)。
    @Published private(set) var baseRemaining: Int
    /// 本日まだ広告視聴による加算枠が残っているか。
    @Published private(set) var adAvailable: Bool
    /// 本日の上限(基礎+広告加算)に到達済みか。
    @Published private(set) var capReached: Bool

    /// サーバー(/api/quota)が返した「広告なしで使える1日の基本回数」。
    /// 「無料は1日◯回まで」のような文言はこの値から組み立てる。サーバー側はKVで
    /// 変更できるため、アプリに数値をハードコードしない。未取得のうちは既定値(5)。
    @Published private(set) var baseDailyUnitsToday: Int

    init(defaults: UserDefaults = .standard) {
        self.defaults = defaults

        // 日付に依存しない設定値のため、日付判定の外で復元する。
        // 前回サーバーから受け取った値が無ければ既定値(5)。
        let baseUnits = (defaults.object(forKey: Keys.baseDailyUnitsFromServer) as? Int) ?? Self.baseDailyUnits
        self.baseDailyUnitsToday = baseUnits

        let today = Self.todayString()
        if defaults.string(forKey: Keys.date) == today {
            self.unitsRemaining = (defaults.object(forKey: Keys.unitsRemaining) as? Int) ?? baseUnits
            self.baseRemaining = (defaults.object(forKey: Keys.baseRemaining) as? Int) ?? baseUnits
            self.adAvailable = (defaults.object(forKey: Keys.adAvailable) as? Bool) ?? true
            self.capReached = defaults.bool(forKey: Keys.capReached)
        } else {
            // 日付が変わっていれば初期値(基礎枠フル)にリセットする。
            self.unitsRemaining = baseUnits
            self.baseRemaining = baseUnits
            self.adAvailable = true
            self.capReached = false
        }
    }

    private static func todayString() -> String {
        let formatter = DateFormatter()
        formatter.calendar = Calendar(identifier: .gregorian)
        formatter.locale = Locale(identifier: "en_US_POSIX")
        formatter.dateFormat = "yyyy-MM-dd"
        return formatter.string(from: Date())
    }

    /// 日付が変わっていればローカルの残量を基礎枠フルへリセットする。
    /// 実際の残量はサーバー応答(apply)で追って是正される。
    func resetForNewDayIfNeeded() {
        let today = Self.todayString()
        guard defaults.string(forKey: Keys.date) != today else { return }
        // サーバーが返した最新の基本回数でリセットする(KVで変更され得るため定数は使わない)。
        unitsRemaining = baseDailyUnitsToday
        baseRemaining = baseDailyUnitsToday
        adAvailable = true
        capReached = false
        persist(date: today)
    }

    /// 今日まだ検索/グラフ取得を試せるか(ローカルミラーでの即時判定)。
    var canScanToday: Bool {
        unitsRemaining > 0
    }

    /// サーバー応答に含まれるquotaをローカルへ反映する。
    /// - `quota` が nil、または `unknown == true` のときは何もしない(サーバー障害時にローカル残量を維持するため)。
    /// - `unlimited == true`(Pro等)のときも何もしない(このストアは無料枠専用のミラーのため)。
    func apply(_ quota: QuotaInfo?) {
        // 設定値(limits)は残量とは別物なので、unknown/unlimitedで早期returnする前に取り込む。
        // 残量不明でも「無料は1日◯回まで」の文言は正しく出せた方がよいため。
        if let baseDailyUnits = quota?.limits?.baseDailyUnits, baseDailyUnits >= 0 {
            baseDailyUnitsToday = baseDailyUnits
            defaults.set(baseDailyUnits, forKey: Keys.baseDailyUnitsFromServer)
        }

        guard let quota, quota.unknown != true, quota.unlimited != true else { return }

        resetForNewDayIfNeeded()

        if let unitsRemaining = quota.unitsRemaining {
            self.unitsRemaining = unitsRemaining
        }
        if let baseRemaining = quota.baseRemaining {
            self.baseRemaining = baseRemaining
        }
        if let adAvailable = quota.adAvailable {
            self.adAvailable = adAvailable
        }
        if let capReached = quota.capReached {
            self.capReached = capReached
        }
        persist(date: Self.todayString())
    }

    /// 楽観的にユニットを1消費する(サーバー応答を待たずUIへ即時反映するため)。0未満にはしない。
    /// サーバー応答が届き次第 `apply(_:)` で正確な値に是正される。
    func consumeLocally() {
        resetForNewDayIfNeeded()
        unitsRemaining = max(0, unitsRemaining - 1)
        baseRemaining = max(0, baseRemaining - 1)
        persist(date: Self.todayString())
    }

    /// リワード広告視聴後、サーバー側の枠加算(+5)が届くまで /api/quota をポーリングして待つ。
    /// 増えたらtrue、タイムアウトしたらfalse。
    ///
    /// 加算はGoogleのサーバーからサーバーへ非同期に届くSSVコールバックで行われるため、
    /// 視聴直後にはまだ反映されていないことがある。この待ちを入れずに「+5されました」と
    /// 表示すると、実際にはまだ増えていない状態をユーザーへ見せてしまう。
    ///
    /// 実装場所をこのストアにした理由: 判定対象の `unitsRemaining` と、その更新経路である
    /// `apply(_:)` を持つのがこのストアであり、外から残量の前後比較を行うより整合性を保ちやすいため。
    func waitForAdGrant(timeoutSeconds: Double = 12) async -> Bool {
        let before = unitsRemaining
        let deadline = Date().addingTimeInterval(timeoutSeconds)

        while Date() < deadline {
            try? await Task.sleep(nanoseconds: 1_000_000_000)
            if Task.isCancelled { return false }
            if let quota = try? await APIClient.shared.quota() {
                apply(quota)
                if unitsRemaining > before { return true }
            }
        }
        return false
    }

    private func persist(date: String) {
        defaults.set(date, forKey: Keys.date)
        defaults.set(unitsRemaining, forKey: Keys.unitsRemaining)
        defaults.set(baseRemaining, forKey: Keys.baseRemaining)
        defaults.set(adAvailable, forKey: Keys.adAvailable)
        defaults.set(capReached, forKey: Keys.capReached)
    }

    // MARK: - OCR お試し枠(無料は1日 freeOcrDailyLimit 回まで、ユニットとは別枠)
    //
    // SP-API連携済みユーザーは検索でユニットを消費しないため、ユニット残量では
    // OCRの利用回数を制限できない。そのためOCRは独立したカウンタで管理する。

    /// 今日のOCR使用回数(日付が変わっていれば0)。
    var ocrUsesToday: Int {
        guard defaults.string(forKey: Keys.ocrDate) == Self.todayString() else { return 0 }
        return defaults.integer(forKey: Keys.ocrCount)
    }

    /// 今日まだ無料でOCRを使えるか。
    var canUseOcrToday: Bool {
        ocrUsesToday < Self.freeOcrDailyLimit
    }

    /// この検索を無料のOCR枠として数えるか。
    /// 読み間違いや該当商品なしでその日の1回が無くならないよう、商品(ASIN)が見つかったときだけ数える。
    nonisolated static func shouldCountOcrUse(isOcr: Bool, isPro: Bool, asin: String?) -> Bool {
        guard isOcr, !isPro, let asin else { return false }
        return !asin.isEmpty
    }

    /// OCR検索を1件記録する。上限の判定はしない(可否は読み取り時に `canUseOcrToday` で見る。
    /// 記録する時点では検索が終わって結果が出ているため)。
    func recordOcrUse() {
        // 日付が変わっていれば ocrUsesToday が0を返すので、そこから数え直す。
        let count = ocrUsesToday + 1
        defaults.set(Self.todayString(), forKey: Keys.ocrDate)
        defaults.set(count, forKey: Keys.ocrCount)
    }
}
