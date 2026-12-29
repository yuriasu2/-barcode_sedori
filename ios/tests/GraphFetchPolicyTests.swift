import Foundation

// グラフ取得前の待ち時間(連続スキャンの判定と、連携・自前キー・再読み込みの組み合わせ)を検証する単体テスト。
// 実行(iosディレクトリで): swiftc -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Store/GraphFetchPolicy.swift tests/GraphFetchPolicyTests.swift -o /tmp/gfp && /tmp/gfp

@main
struct GraphFetchPolicyTests {
    static var failures = 0
    static func check(_ cond: Bool, _ name: String) {
        if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
    }

    static func main() {
        check(GraphFetchPolicy.isRapidScan(secondsSincePreviousScan: 0), "0秒は連続スキャン")
        check(GraphFetchPolicy.isRapidScan(secondsSincePreviousScan: 6.99), "6.99秒は連続スキャン")
        check(!GraphFetchPolicy.isRapidScan(secondsSincePreviousScan: 7), "ちょうど7秒は連続スキャンではない")
        check(!GraphFetchPolicy.isRapidScan(secondsSincePreviousScan: nil), "最初のスキャン(nil)は連続スキャンではない")
        check(!GraphFetchPolicy.isRapidScan(secondsSincePreviousScan: -1), "負の値は連続スキャンではない")

        for isLinked in [false, true] {
            for usesOwnKey in [false, true] {
                for isRapid in [false, true] {
                    for isRetry in [false, true] {
                        let expected: TimeInterval = (isLinked && !usesOwnKey && isRapid && !isRetry) ? 7 : 0
                        let actual = GraphFetchPolicy.delaySeconds(
                            isLinked: isLinked, usesOwnKeepaKey: usesOwnKey, isRapidScan: isRapid, isRetry: isRetry
                        )
                        check(actual == expected,
                              "連携=\(isLinked) 自前キー=\(usesOwnKey) 連続=\(isRapid) 再読み込み=\(isRetry) → \(expected)秒")
                    }
                }
            }
        }

        exit(failures == 0 ? 0 : 1)
    }
}
