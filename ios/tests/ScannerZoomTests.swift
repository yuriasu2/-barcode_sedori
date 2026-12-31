import CoreGraphics
import Foundation

// ピンチズームの倍率計算(ScannerZoom)の単体テスト。
// 実行(iosディレクトリで): swiftc -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache BarcodeSedori/Sources/Scanner/ScannerZoom.swift tests/ScannerZoomTests.swift -o /tmp/sz && /tmp/sz

nonisolated(unsafe) var failures = 0
func check(_ cond: Bool, _ name: String) {
    if cond { print("PASS: \(name)") } else { print("FAIL: \(name)"); failures += 1 }
}

func near(_ a: CGFloat, _ b: CGFloat) -> Bool { abs(a - b) < 0.0001 }

func zoom(
    _ kind: ScannerCameraKind,
    _ factors: [CGFloat],
    auto: Bool = true,
    min: CGFloat = 1,
    max: CGFloat = 100
) -> ScannerZoom {
    ScannerZoom(
        kind: kind, switchOverFactors: factors,
        minDeviceFactor: min, maxDeviceFactor: max, isAutoLensSwitchingEnabled: auto
    )
}

@main
struct ScannerZoomTests {
    static func main() {
        // Triple [2,8](望遠4倍)
        let pro = zoom(.triple, [2, 8])
        let proOff = zoom(.triple, [2, 8], auto: false)
        check(near(pro.baseDeviceFactor, 2), "Triple[2,8] オンの基準は2.0")
        check(near(proOff.baseDeviceFactor, 1.99), "Triple[2,8] オフの基準は1.99")
        check(near(pro.maxDisplayZoom, 8), "Triple[2,8] 上限は8倍")
        check(near(pro.deviceFactor(forDisplayZoom: 4), 8), "Triple[2,8] 表示4倍はデバイス8")
        check(near(pro.deviceFactor(forDisplayZoom: 1), 2), "Triple[2,8] オンの1倍はデバイス2")
        check(near(proOff.deviceFactor(forDisplayZoom: 1), 1.99), "Triple[2,8] オフの1倍はデバイス1.99")
        check(near(proOff.deviceFactor(forDisplayZoom: 1.5), 3), "Triple[2,8] オフでも拡大中はwide×表示倍率")

        // Triple [2,6](望遠3倍)
        let tri3 = zoom(.triple, [2, 6])
        check(near(tri3.maxDisplayZoom, 6), "Triple[2,6] 上限は6倍")
        check(near(tri3.deviceFactor(forDisplayZoom: 3), 6), "Triple[2,6] 表示3倍はデバイス6")

        // DualWide [2](望遠なし)
        let dw = zoom(.dualWide, [2])
        check(near(dw.baseDeviceFactor, 2), "DualWide オンの基準は2.0")
        check(near(zoom(.dualWide, [2], auto: false).baseDeviceFactor, 1.99), "DualWide オフの基準は1.99")
        check(near(dw.maxDisplayZoom, 5), "DualWide 上限は5倍")
        check(near(dw.deviceFactor(forDisplayZoom: 5), 10), "DualWide 表示5倍はデバイス10")

        // Dual [2](メイン+望遠)
        let dual = zoom(.dual, [2], auto: false)
        check(near(dual.baseDeviceFactor, 1), "Dual 基準は1.0(オフでも)")
        check(near(dual.maxDisplayZoom, 4), "Dual 上限は望遠の2倍=4倍")
        check(near(dual.deviceFactor(forDisplayZoom: 2), 2), "Dual 表示2倍はデバイス2")

        // Wide []
        let wide = zoom(.wide, [], auto: false)
        check(near(wide.baseDeviceFactor, 1), "Wide 基準は1.0")
        check(near(wide.maxDisplayZoom, 5), "Wide 上限は5倍")
        check(near(wide.deviceFactor(forDisplayZoom: 3), 3), "Wide 表示3倍はデバイス3")

        // 吸着と範囲外
        check(pro.clampedDisplayZoom(1.04) == 1, "1.04は1倍に吸着")
        check(near(pro.clampedDisplayZoom(1.05), 1.05), "1.05は拡大")
        check(near(proOff.deviceFactor(forDisplayZoom: 1.04), 1.99), "吸着した1倍は基準を使う")
        check(pro.clampedDisplayZoom(0.3) == 1, "1倍未満にはしない")
        check(near(pro.clampedDisplayZoom(100), 8), "上限を超えない")
        check(pro.clampedDisplayZoom(.nan) == 1, "NaNは1倍")
        check(pro.clampedDisplayZoom(.infinity) == 1, "無限大は1倍")

        // デバイスの上限・下限
        let limited = zoom(.triple, [2, 8], max: 10)
        check(near(limited.maxDisplayZoom, 5), "デバイス上限10なら表示は5倍まで")
        check(near(limited.deviceFactor(forDisplayZoom: 8), 10), "デバイス上限を超えない")
        let tiny = zoom(.triple, [2, 8], max: 1.5)
        check(near(tiny.maxDisplayZoom, 1), "上限がwide未満でも表示上限は1以上")
        check(near(tiny.baseDeviceFactor, 1.5), "基準もデバイス上限に収める")
        check(near(zoom(.wide, [], min: 2).baseDeviceFactor, 2), "基準はデバイス下限以上")

        // 切り替え倍率が空・想定外
        for kind in [ScannerCameraKind.triple, .dualWide, .dual, .wide] {
            let z = zoom(kind, [], auto: false)
            check(near(z.baseDeviceFactor, 1) && near(z.maxDisplayZoom, 5), "切り替え倍率なし \(kind)")
        }
        let odd = zoom(.triple, [0, -1, .nan, .infinity])
        check(near(odd.baseDeviceFactor, 1) && near(odd.maxDisplayZoom, 5), "不正な切り替え倍率は無視")
        let oneOnly = zoom(.triple, [2])
        check(near(oneOnly.maxDisplayZoom, 5), "Tripleで切り替え倍率が1つなら望遠なし扱い")
        let broken = zoom(.wide, [], min: .nan, max: .nan)
        check(near(broken.baseDeviceFactor, 1) && near(broken.maxDisplayZoom, 1), "デバイス倍率が不正でも安全な値")

        // 表示文字列
        check(ScannerZoom.label(forDisplayZoom: 2.5) == "2.5×", "倍率の表示")
        check(ScannerZoom.label(forDisplayZoom: 4) == "4.0×", "整数倍も小数1桁")
        check(ScannerZoom.accessibilityLabel(forDisplayZoom: 2.5) == "ズーム 2.5倍", "読み上げ")

        if failures > 0 { exit(1) }
    }
}
