import Foundation

/// OCRテキストからISBN/JANを取り出す純粋ロジック(UIKit非依存)。
enum OcrCodeExtractor {
    /// ISBN: 97[89] + 10桁 = 13桁。ハイフン・スペース除去後の文字列に対してマッチ。
    static let isbnRegex = try! NSRegularExpression(pattern: "97[89]\\d{10}")
    /// JAN: 13桁の数字列(前後に数字が続くものは除外)。
    /// 以前は「4始まり」のみ(日本の国番号45/49)だったが、日本で売られる海外メーカー品
    /// (例: ティファール 3121040086841 はフランスの3始まり)がOCRで読めなかったため、
    /// 全プレフィックスに広げた。除外するプレフィックスは isAcceptableJan で判定する。
    static let janRegex = try! NSRegularExpression(pattern: "(?<!\\d)\\d{13}(?!\\d)")
    /// ISBN-10: 4始まり9桁+チェック文字(数字またはX)。
    /// 前後に数字が続く場合(13桁コードの一部など)は除外するため境界条件付き。
    static let isbn10Regex = try! NSRegularExpression(pattern: "(?<!\\d)4\\d{8}[0-9X](?!\\d)")

    /// OCRテキストからISBN(13桁/10桁)/JANを抽出する。ハイフン・スペースは無視。
    ///
    /// ISBN-13: バーコード直下の裸の数字(ハイフンなしの連続13桁)は読まない —
    /// バーコード自体が読める状態のため、バーコードモードで読むべき。
    /// 採用は「ISBN」表記を含む行、またはハイフン区切りで印字された番号のみ
    /// (誤読対策。EAN13チェックデジットだけでは1/10の確率で偶然一致するため、
    /// 書籍は「ISBN」表記・ハイフンという追加の手がかりで絞り込む)。
    ///
    /// JAN: 裸の連続13桁でも採用する(ユーザー要望2026-08。バーコードが読み取りにくい
    /// 場面でOCRが使えないと本来の代替手段の役目を果たせないため)。ISBNのような
    /// 追加の手がかりが無い分、誤読対策はEAN13チェックデジットのみになる。
    /// 以前は4始まりのみ許可していたが、海外メーカー品(ティファール 3121040086841 など
    /// 3始まり=フランス)も日本で流通するため、任意の国番号を許可する。ただし次は除外:
    /// 2始まり(店舗内コード等でAmazonに商品が無い)、191/192(日本図書コード2段目。
    /// バーコードモードの除外と同じ)、978/979(ISBN。上のISBN規則で別扱い)。
    ///
    /// 10桁(ISBN-10, 4始まり, 末尾X可): ISBN表記・ハイフンがなくても採用
    /// (バーコード下に10桁表記は存在しないため)。ISBN-13に変換して返す。
    ///
    /// いずれもチェックデジット検証に合格したもののみ。
    static func extractCode(fromRaw raw: String) -> String? {
        let noSpace = raw.uppercased()
            .replacingOccurrences(of: " ", with: "")
            .replacingOccurrences(of: "\u{3000}", with: "") // 全角スペース
        let hasIsbnPrefix = noSpace.contains("ISBN")
        let cleaned = noSpace.replacingOccurrences(of: "-", with: "")

        // 13桁 (ISBN-13)。裸の連続13桁は不採用(理由は上のコメント参照)。
        if let code = firstMatch(regex: isbnRegex, in: cleaned),
           EAN13Validator.isValid(code),
           hasIsbnPrefix || containsHyphenated(code: code, in: noSpace) {
            return code
        }

        // 13桁 (JAN)。裸の連続13桁でも採用する(理由は上のコメント参照)。
        // 行内に13桁が複数ある場合に備え、全マッチから最初に条件を満たすものを採る。
        if let code = allMatches(regex: janRegex, in: cleaned)
            .first(where: { EAN13Validator.isValid($0) && isAcceptableJan($0) }) {
            return code
        }

        // 10桁 (ISBN-10)
        if let code10 = firstMatch(regex: isbn10Regex, in: cleaned),
           ISBN10Validator.isValid(code10) {
            return ISBN10Validator.toIsbn13(code10)
        }

        return nil
    }

    /// text中に、codeの数字列が「ハイフンを1つ以上挟んだ形」で出現するかを判定する。
    private static func containsHyphenated(code: String, in text: String) -> Bool {
        var pattern = ""
        for (i, ch) in code.enumerated() {
            pattern += String(ch)
            if i < code.count - 1 { pattern += "-?" }
        }
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return false }
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        for match in regex.matches(in: text, options: [], range: range) {
            if let matchRange = Range(match.range, in: text), text[matchRange].contains("-") {
                return true
            }
        }
        return false
    }

    private static func firstMatch(regex: NSRegularExpression, in text: String) -> String? {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        guard let match = regex.firstMatch(in: text, options: [], range: range),
              let matchRange = Range(match.range, in: text)
        else {
            return nil
        }
        return String(text[matchRange])
    }

    /// JANとして採用してよいプレフィックスか(理由は extractCode のコメント参照)。
    private static func isAcceptableJan(_ code: String) -> Bool {
        if code.hasPrefix("2") { return false }
        if code.hasPrefix("191") || code.hasPrefix("192") { return false }
        if code.hasPrefix("978") || code.hasPrefix("979") { return false }
        return true
    }

    private static func allMatches(regex: NSRegularExpression, in text: String) -> [String] {
        let range = NSRange(text.startIndex..<text.endIndex, in: text)
        return regex.matches(in: text, options: [], range: range).compactMap { m in
            Range(m.range, in: text).map { String(text[$0]) }
        }
    }
}

/// EAN-13チェックデジット検証(OCR誤読対策)。
enum EAN13Validator {
    /// 先頭12桁からチェックデジットを計算する。
    static func checkDigit(body12: [Int]) -> Int {
        var sum = 0
        for i in 0..<12 {
            let weight = (i % 2 == 0) ? 1 : 3
            sum += body12[i] * weight
        }
        let mod = sum % 10
        return mod == 0 ? 0 : 10 - mod
    }

    static func isValid(_ code: String) -> Bool {
        guard code.count == 13, code.allSatisfy({ $0.isNumber }) else { return false }
        let digits = code.compactMap { $0.wholeNumberValue }
        guard digits.count == 13 else { return false }
        return checkDigit(body12: Array(digits[0..<12])) == digits[12]
    }
}

/// ISBN-10チェックデジット検証とISBN-13への変換。
enum ISBN10Validator {
    /// ISBN-10のチェックデジット検証(モジュラス11、ウェイト10〜2、チェック文字X=10)。
    static func isValid(_ code: String) -> Bool {
        guard code.count == 10 else { return false }
        let chars = Array(code)
        var sum = 0
        for i in 0..<9 {
            guard let d = chars[i].wholeNumberValue, chars[i].isNumber else { return false }
            sum += d * (10 - i)
        }
        let checkChar = chars[9]
        let checkValue: Int
        if checkChar == "X" {
            checkValue = 10
        } else if let d = checkChar.wholeNumberValue, checkChar.isNumber {
            checkValue = d
        } else {
            return false
        }
        return (sum + checkValue) % 11 == 0
    }

    /// ISBN-10 → ISBN-13 (978プレフィックス付与+EAN-13チェックデジット再計算)。
    static func toIsbn13(_ isbn10: String) -> String {
        let body9 = String(isbn10.prefix(9))
        let body12String = "978" + body9
        let body12 = body12String.compactMap { $0.wholeNumberValue }
        let cd = EAN13Validator.checkDigit(body12: body12)
        return body12String + String(cd)
    }
}
