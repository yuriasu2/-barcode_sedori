import Foundation

/// 仕入れ内容で使う価格一式。保存値(検索した時点のもの)を起点に、開いたときに取り直した
/// 検索結果を合成する。画面に依存しない純粋な処理にして単体テストできるようにしている。
struct PriceSnapshot: Equatable {
    var offers: OffersResult?
    var landedPrices: LandedPrices?
    var plainPrices: LandedPrices?
    var sellerCounts: ProfitInputs.ConditionCounts?

    /// 取り直した検索結果を合成する。使えない結果ならnil。
    /// - Parameter expectedAsin: 同じJANに複数のASINがあるため、別の商品の価格を混ぜないように照合する。
    /// - Returns: newSucceeded・usedSucceededは新品・中古それぞれを取得できたか。
    func merging(_ result: SearchResult, expectedAsin: String) -> (snapshot: PriceSnapshot, newSucceeded: Bool, usedSucceeded: Bool)? {
        guard result.asin == expectedAsin, let fresh = result.offers else { return nil }
        // サーバーはAmazonからの取得に失敗した区分を「オファー空・出品者数null」で返す。
        // 本当に出品が無いときは0なので、出品者数がnullの区分は失敗とみなして前の値を残す。
        let counts = result.profitInputs?.sellerCounts
        let newSucceeded = counts?.new != nil
        let usedSucceeded = counts?.used != nil
        guard newSucceeded || usedSucceeded else { return nil }

        var merged = self
        merged.offers = OffersResult(
            source: fresh.source,
            // 参考価格(referencePrice)は新品側の値から作られるため、新品が失敗なら前の値を残す。
            referencePrice: newSucceeded ? fresh.referencePrice : offers?.referencePrice,
            newCount: newSucceeded ? fresh.newCount : offers?.newCount,
            usedCount: usedSucceeded ? fresh.usedCount : offers?.usedCount,
            releaseDate: fresh.releaseDate ?? offers?.releaseDate,
            new: newSucceeded ? fresh.new : offers?.new,
            used: usedSucceeded ? fresh.used : offers?.used
        )
        merged.sellerCounts = ProfitInputs.ConditionCounts(
            new: newSucceeded ? counts?.new : sellerCounts?.new,
            used: usedSucceeded ? counts?.used : sellerCounts?.used
        )
        merged.plainPrices = Self.prices(
            new: newSucceeded ? result.prices?.new : plainPrices?.new,
            used: usedSucceeded ? result.prices?.used : plainPrices?.used
        )
        // Keepa由来の送料込み最安値は、取得できた区分では消す
        // (出品が無くなったのに古いKeepa価格へ落ちるのを防ぐ)。
        merged.landedPrices = Self.prices(
            new: newSucceeded ? nil : landedPrices?.new,
            used: usedSucceeded ? nil : landedPrices?.used
        )
        return (merged, newSucceeded, usedSucceeded)
    }

    /// 両方nilならペアごとnilにする(空のペアがあると、価格カードの簡易価格が
    /// plainPrices ?? landedPrices で後者を参照できなくなるため)。
    private static func prices(new: Int?, used: Int?) -> LandedPrices? {
        new == nil && used == nil ? nil : LandedPrices(new: new, used: used)
    }

    /// 取り直した価格で出品価格を入れ直してよいか。手で直した価格・入力中の価格・
    /// 保存済みの商品の価格は変えない。
    static func shouldReplacePrice(
        isNewItem: Bool,
        current: Int?,
        lastAutoFilled: Int?,
        isEditing: Bool
    ) -> Bool {
        isNewItem && !isEditing && current == lastAutoFilled
    }
}
