import CoreGraphics
import Foundation

/// スキャンに使う背面カメラの種類。
enum ScannerCameraKind {
    /// 超広角+広角(メイン)+望遠
    case triple
    /// 超広角+広角(メイン)
    case dualWide
    /// 広角(メイン)+望遠
    case dual
    /// 広角(メイン)のみ
    case wide
}

/// ピンチズームの倍率計算(UIKit/AVFoundationに依存しない。swiftc 単体テストで検証する)。
///
/// 「表示倍率」は画面に出す倍率(1倍=ピンチしていないときの見え方)、
/// 「デバイス倍率」は AVCaptureDevice.videoZoomFactor に設定する値。
/// 拡大中のデバイス倍率は「メインカメラの等倍(wide) × 表示倍率」、1倍のときだけ基準を使う。
struct ScannerZoom: Equatable {
    /// これ未満の表示倍率は1倍とみなす(指を戻したときに1倍へ確実に戻るように)。
    static let snapThreshold: CGFloat = 1.05
    /// 望遠が無い機種の表示倍率の上限。
    static let maxDisplayZoomWithoutTelephoto: CGFloat = 5
    /// 「カメラの自動切り替え」オフの基準を、超広角から切り替わる倍率のすぐ下にするための係数。
    static let ultraWideHoldRatio: CGFloat = 0.995

    /// 表示倍率1倍のときのデバイス倍率。
    let baseDeviceFactor: CGFloat
    /// 表示倍率の上限(1以上)。
    let maxDisplayZoom: CGFloat
    /// メインカメラの等倍にあたるデバイス倍率。
    private let wideFactor: CGFloat
    private let minDeviceFactor: CGFloat
    private let maxDeviceFactor: CGFloat

    /// - Parameters:
    ///   - switchOverFactors: virtualDeviceSwitchOverVideoZoomFactors(単眼は空)。
    ///   - isAutoLensSwitchingEnabled: 設定「カメラの自動切り替え」。
    ///     超広角を含むカメラの1倍の基準だけが変わる。
    init(
        kind: ScannerCameraKind,
        switchOverFactors: [CGFloat],
        minDeviceFactor: CGFloat,
        maxDeviceFactor: CGFloat,
        isAutoLensSwitchingEnabled: Bool
    ) {
        // 想定外の値でも安全な範囲にする。
        let lower = minDeviceFactor.isFinite && minDeviceFactor > 0 ? minDeviceFactor : 1
        let upper = maxDeviceFactor.isFinite ? max(maxDeviceFactor, lower) : lower
        self.minDeviceFactor = lower
        self.maxDeviceFactor = upper

        // 1以下や非有限の切り替え倍率は使わない。
        let factors = switchOverFactors.filter { $0.isFinite && $0 > 1 }.sorted()

        var wide: CGFloat = 1
        var base: CGFloat = 1
        var telephoto: CGFloat?
        switch kind {
        case .triple, .dualWide:
            if let first = factors.first {
                wide = first
                base = isAutoLensSwitchingEnabled ? first : first * Self.ultraWideHoldRatio
                if kind == .triple, let last = factors.last, last > first {
                    telephoto = last / first
                }
            }
        case .dual:
            telephoto = factors.first
        case .wide:
            break
        }

        self.wideFactor = wide
        self.baseDeviceFactor = min(max(base, lower), upper)
        let limit = telephoto.map { $0 * 2 } ?? Self.maxDisplayZoomWithoutTelephoto
        self.maxDisplayZoom = max(1, min(limit, upper / wide))
    }

    /// 表示倍率を1倍〜上限に収め、1倍の近くは1倍に吸着させる。
    func clampedDisplayZoom(_ zoom: CGFloat) -> CGFloat {
        guard zoom.isFinite else { return 1 }
        let clamped = min(max(zoom, 1), maxDisplayZoom)
        return clamped < Self.snapThreshold ? 1 : clamped
    }

    /// 表示倍率をデバイス倍率へ変換する(デバイスの最小・最大倍率に収める)。
    func deviceFactor(forDisplayZoom zoom: CGFloat) -> CGFloat {
        let display = clampedDisplayZoom(zoom)
        guard display > 1 else { return baseDeviceFactor }
        return min(max(wideFactor * display, minDeviceFactor), maxDeviceFactor)
    }

    /// 画面に出す倍率の文字列("2.5×")。
    static func label(forDisplayZoom zoom: CGFloat) -> String {
        String(format: "%.1f×", Double(zoom))
    }

    /// 読み上げ用の文字列("ズーム 2.5倍")。
    static func accessibilityLabel(forDisplayZoom zoom: CGFloat) -> String {
        String(format: "ズーム %.1f倍", Double(zoom))
    }
}
