import Foundation

/// 発売日(ISO形式の文字列)の表示用の整形。
/// Dateへ変換するとタイムゾーンで1日ずれることがあるため、文字列の先頭部分から組み立てる。
enum ReleaseDateText {
    /// "2025-06-17"(時刻付きも可)→"2025/6/17"、"2025-06"→"2025/6"、"2025"→"2025"。
    /// 解釈できない・無いときは"-"。
    static func format(_ isoText: String?) -> String {
        guard let datePart = isoText?.split(whereSeparator: { $0 == "T" || $0 == " " }).first else { return "-" }
        let parts = datePart.split(separator: "-", omittingEmptySubsequences: false)
        guard (1...3).contains(parts.count), parts[0].count == 4,
              parts.allSatisfy({ !$0.isEmpty && $0.allSatisfy { "0123456789".contains($0) } })
        else { return "-" }
        let numbers = parts.compactMap { Int($0) }
        guard numbers.count == parts.count else { return "-" }
        if numbers.count >= 2, !(1...12).contains(numbers[1]) { return "-" }
        if numbers.count == 3, !(1...31).contains(numbers[2]) { return "-" }
        return numbers.map(String.init).joined(separator: "/")
    }
}
