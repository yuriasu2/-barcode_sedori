import Foundation

/// 商品コードを検索用の13桁(EAN-13)へそろえる。
/// 8桁(EAN-8)は先頭に00000、12桁(UPC-A)は先頭に0を付ける。GTINは先頭0埋めでも
/// チェックデジットが保たれるため、13桁化したコードを EAN13Validator で検証すれば
/// 元の規格のチェックデジット検証と等価になる。
/// OCR経路では使わない(誤読で8/12桁が混ざるのを避けるため)。
enum ProductCodeNormalizer {
    /// 8/12/13桁の数字を検証して13桁にして返す。桁数・数字・チェックデジットが不正なら nil。
    static func normalizeToEan13(_ raw: String) -> String? {
        guard raw.allSatisfy({ $0.isASCII && $0.isNumber }) else { return nil }
        let padded: String
        switch raw.count {
        case 8: padded = "00000" + raw
        case 12: padded = "0" + raw
        case 13: padded = raw
        default: return nil
        }
        return EAN13Validator.isValid(padded) ? padded : nil
    }
}
