import Foundation

/// 検索タブの価格カードに出す粗利(価格 − 手数料)。仕入れ値は引かない。
struct GrossProfit: Equatable {
    /// 粗利(円)。手数料が価格を上回ればマイナス。
    let amount: Int
    /// 手数料が概算のとき true。
    let isEstimated: Bool
    /// FBAを使う設定なのにFBA手数料が分からず、自己発送の手数料で計算したとき true。
    let excludesFba: Bool

    /// landedと同じ価格の項目がfeeTableに無い(表そのものが無い場合を含む)ときはnil。
    static func calculate(landed: Int?, feeTable: [FeeEntry]?, useFba: Bool) -> GrossProfit? {
        guard let landed, let entry = feeTable?.first(where: { $0.landed == landed }) else { return nil }
        let fee = useFba ? (entry.fba ?? entry.fbm) : entry.fbm
        return GrossProfit(
            amount: landed - fee,
            isEstimated: entry.estimated,
            excludesFba: useFba && entry.fba == nil
        )
    }

    /// 例: 「粗利 1,005円」「粗利 約1,005円」「粗利 約-120円」。
    var displayText: String {
        "粗利 \(isEstimated ? "約" : "")\(Self.grouped(amount))円"
    }

    /// 端末の言語・地域設定に左右されない3桁区切り。
    private static func grouped(_ value: Int) -> String {
        var digits = String(value.magnitude)
        var index = digits.count - 3
        while index > 0 {
            digits.insert(",", at: digits.index(digits.startIndex, offsetBy: index))
            index -= 3
        }
        return value < 0 ? "-" + digits : digits
    }
}
