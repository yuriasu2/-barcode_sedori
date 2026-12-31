import SwiftUI
import AVFoundation
import Vision
import UIKit

/// バーコード検出結果(スキャンされたコードと、プレビュー座標系での枠)
struct ScannedBarcode: Equatable {
    let code: String
    let symbology: AVMetadataObject.ObjectType
}

/// カメラの自動切り替えに対応する機種かどうか。スキャナと設定画面の両方で使う。
/// (デバイスの問い合わせだけなので、カメラ権限は要求しない)
enum ScannerCameraSupport {
    /// オートフォーカスできる超広角があり、超広角と広角をまとめた仮想デバイスがある。
    /// 固定焦点の超広角は、切り替わるとぼやけるおそれがあるため対象外。
    static let supportsAutoLensSwitching: Bool = {
        guard let ultraWide = AVCaptureDevice.default(.builtInUltraWideCamera, for: .video, position: .back),
              ultraWide.isFocusModeSupported(.continuousAutoFocus) else { return false }
        return AVCaptureDevice.default(.builtInDualWideCamera, for: .video, position: .back) != nil
    }()
}

/// AVCaptureMetadataOutputでEAN13を検出するカメラビュー(CHANGES-v2.md準拠)。
/// - 対応シンボロジーはEAN-13のみ。
/// - 192/191始まりのコード(日本図書コード2段目)はdelegate段階で無視する(ハイライトもコールバックもしない)。
/// - 読み取り音は出さない。触覚フィードバックのみ残す。
/// - デデュープは「直前と同じコードは読まない、別のコードで解除」方式。
/// - OCRモード時はAVCaptureVideoDataOutput + VisionのVNRecognizeTextRequestでISBN/JANを抽出する。
///   バーコードモード時はVision処理を止める(電力節約)。
struct ScannerView: UIViewRepresentable {
    /// バーコード/OCRいずれかで確定したコードが検出されるたびに呼ばれる
    var onScan: (ScannedBarcode) -> Void
    /// true: OCRモード(Visionでテキスト認識) / false: バーコードモード(AVCaptureMetadataOutput)
    var isOCRMode: Bool
    /// true: 検索タブ表示中でカメラを動かす / false: 非表示なのでセッションを止めて電力節約
    var isActive: Bool
    /// true: 対応機種でメインカメラと超広角を自動で切り替える / false: 対応機種は1倍のとき超広角+2倍相当
    /// (非対応機種はどちらでも広角が基準)。拡大中はどちらもiOSの自動選択。
    var isAutoLensSwitchingEnabled: Bool
    /// 読み取り確定から次の読み取りまでのクールダウン秒数(未連携7秒 / 連携済み1秒)。
    var emitCooldown: TimeInterval
    /// 手入力検索がクールダウンで弾かれたときに、カメラ上の「あと◯秒」オーバーレイを
    /// 出すための通知。スキャンと同じ見た目で伝えるため専用のポップアップは出さない。
    var cooldownNotice: CooldownNotice?
    /// 「あと◯秒」の下に添える理由・改善方法の一文(nilなら秒数だけ)。
    /// 長い待ち時間(共有Keepaキーを使う端末の7秒)のときだけ渡す想定。
    /// 待たされる理由と解消手段を同時に示さないと、ただ遅いアプリに見えるため。
    var cooldownHint: String?

    /// 「あと◯秒」を出す指示。idが変わったときだけ表示する(同じ内容の再表示を防ぐ)。
    struct CooldownNotice: Equatable {
        let id: UUID
        let remaining: Int
    }

    func makeUIView(context: Context) -> ScannerContainerView {
        let view = ScannerContainerView()
        view.onScan = onScan
        view.isOCRMode = isOCRMode
        view.emitCooldown = emitCooldown
        view.cooldownHint = cooldownHint
        view.isActiveState = isActive
        view.isAutoLensSwitchingEnabled = isAutoLensSwitchingEnabled
        if isActive { view.startSession() }
        return view
    }

    func updateUIView(_ uiView: ScannerContainerView, context: Context) {
        uiView.onScan = onScan
        uiView.isOCRMode = isOCRMode
        uiView.emitCooldown = emitCooldown
        uiView.cooldownHint = cooldownHint
        uiView.isAutoLensSwitchingEnabled = isAutoLensSwitchingEnabled
        uiView.setActive(isActive)
        uiView.applyCooldownNotice(cooldownNotice)
    }

    static func dismantleUIView(_ uiView: ScannerContainerView, coordinator: ()) {
        uiView.resumeEnclosingScroll()
        uiView.stopSession()
    }
}

/// カメラプレビュー+検出枠ハイライトを保持するUIView。
final class ScannerContainerView: UIView {
    var onScan: ((ScannedBarcode) -> Void)?

    /// 現在セッションを動かすべき状態か(検索タブの表示状態と同期)。メインスレッドからのみアクセス。
    /// ScannerView(struct)側からmakeUIViewで初期状態を直接代入するため fileprivate。
    fileprivate var isActiveState = false

    /// OCRモードの切り替え。trueにするとバーコード検出を止めてVisionでのテキスト認識を行う。
    /// SwiftUI側(メインスレッド)から書き込まれ、videoDataQueue/sessionQueueから読み取られるため
    /// スレッドセーフなラッパー(isOCRModeBox)経由でアクセスする。
    var isOCRMode: Bool {
        get { isOCRModeBox.value }
        set {
            let oldValue = isOCRModeBox.value
            isOCRModeBox.value = newValue
            guard oldValue != newValue else { return }
            // モード切替時はデデュープ状態をリセットする。
            // (バーコードで読んだ直後に同じ本をOCRで読むケースを抑止しないため)
            DispatchQueue.main.async { [weak self] in
                self?.lastCode = nil
            }
        }
    }
    private let isOCRModeBox = BoolBox(false)

    /// カメラの自動切り替え設定。SwiftUI側(メインスレッド)から書き込まれ、sessionQueueから読み取る。
    /// 値が変わったときは、構成済みのセッションの倍率だけを設定し直す(カメラは差し替えない)。
    var isAutoLensSwitchingEnabled: Bool {
        get { isAutoLensSwitchingEnabledBox.value }
        set {
            let oldValue = isAutoLensSwitchingEnabledBox.value
            isAutoLensSwitchingEnabledBox.value = newValue
            guard oldValue != newValue else { return }
            sessionQueue.async { [weak self] in
                self?.applyZoom()
            }
        }
    }
    private let isAutoLensSwitchingEnabledBox = BoolBox(false)

    private let captureSession = AVCaptureSession()
    private var previewLayer: AVCaptureVideoPreviewLayer?
    private let metadataOutput = AVCaptureMetadataOutput()
    private let videoDataOutput = AVCaptureVideoDataOutput()

    private let sessionQueue = DispatchQueue(label: "com.example.barcodesedori.scanner.session")
    private let videoDataQueue = DispatchQueue(label: "com.example.barcodesedori.scanner.videodata")

    /// 検出枠のハイライトレイヤー
    private let highlightLayer = CAShapeLayer()

    /// デデュープ管理: 直前に読み取ったコード。別コードを読むまで同じコードは再通知しない。
    /// バーコード/OCR経由で共通の抑止とする。(メインスレッドからのみアクセス)
    private var lastCode: String?
    /// クールダウン秒数。SwiftUI側(ScannerView)から注入する(未連携7秒 / 連携済み1秒)。既定1秒。
    /// 最後に検索した時刻自体は手入力検索と共有するためSearchCooldownStoreが持つ。
    var emitCooldown: TimeInterval = 1.0

    /// 「あと◯秒」に添える一文(SwiftUI側から注入)。nilなら秒数だけを出す。
    var cooldownHint: String?

    /// クールダウン中に別コードを読み取ろうとしたとき「あと◯秒」を出す小さなオーバーレイ。
    /// ヒント付きだと2行になるためピル(背景)はコンテナ側に持たせ、ラベルは中身だけを描く。
    private let cooldownOverlay = UIView()
    private let cooldownLabel = UILabel()
    /// オーバーレイ自動非表示のワークアイテム(再スケジュール時にキャンセルする)。
    private var hideCooldownOverlayWork: DispatchWorkItem?
    /// 手入力検索から渡された「あと◯秒」通知のうち、直近で表示済みのもののid。
    /// updateUIViewは様々な理由で何度も呼ばれるため、新しいidのときだけ表示する。
    private var lastShownCooldownNoticeId: UUID?

    /// スキャン枠(画面上部)。0..1の相対座標(表示座標系、y原点は上)
    /// この矩形はUIレイヤーでの枠描画にも、AVCaptureのrectOfInterest計算にも使う。
    private let scanRectRatio = CGRect(x: 0.1, y: 0.12, width: 0.8, height: 0.32)

    // MARK: - ピンチズーム

    /// 使用中のカメラ。sessionQueue上でのみアクセスする。
    private var captureDevice: AVCaptureDevice?
    /// ピントの範囲を拡大中(.none)にしているか。sessionQueue上でのみアクセスする。
    private var isFocusRangeZoomed = false
    /// sessionQueueへ渡す最新の表示倍率。
    private let requestedZoomBox = LatestZoomBox()
    /// 倍率の上限などの情報。セッション構成後に届く。メインスレッドからのみアクセス。
    private var zoomLimits: ScannerZoom?
    /// 現在の表示倍率。メインスレッドからのみアクセス。
    private var displayZoom: CGFloat = 1
    /// ピンチ開始時の表示倍率(ピンチ中でなければnil)。
    private var pinchStartZoom: CGFloat?
    /// ピンチ中にパンを止めている親のスクロールビュー。
    private weak var pausedScrollView: UIScrollView?
    /// 拡大中だけ出す倍率のラベル。
    private let zoomOverlay = UIView()
    private let zoomLabel = UILabel()

    // MARK: - OCR (Vision)

    /// OCR処理のスロットル(0.3秒間隔)
    private var lastOCRRequestTime: Date = .distantPast
    private let ocrThrottleInterval: TimeInterval = 0.3
    /// Vision処理中に多重実行しないためのフラグ(videoDataQueue上でのみアクセス)
    private var isProcessingOCR = false

    /// 直近フレームの「アップライト画像」のアスペクト比(幅/高さ)。
    /// .rightで起こすため upright幅=バッファ高さ, upright高さ=バッファ幅。
    /// videoDataQueue上でのみ更新し、OCR確定時に値としてmainへ渡す(共有状態にしない)。
    private var lastUprightAspect: CGFloat = 1080.0 / 1920.0

    override init(frame: CGRect) {
        super.init(frame: frame)
        backgroundColor = .black
        setupHighlightLayer()
        setupCooldownOverlay()
        setupZoom()
    }

    required init?(coder: NSCoder) {
        super.init(coder: coder)
        backgroundColor = .black
        setupHighlightLayer()
        setupCooldownOverlay()
        setupZoom()
    }

    /// 「あと◯秒」オーバーレイ(中央のピル)を用意する。既定は非表示。
    /// ヒントの有無で1行にも2行にもなるため、高さは固定せず中身に合わせて伸ばす。
    private func setupCooldownOverlay() {
        cooldownOverlay.backgroundColor = UIColor.black.withAlphaComponent(0.6)
        cooldownOverlay.layer.cornerRadius = 14
        cooldownOverlay.layer.masksToBounds = true
        cooldownOverlay.isHidden = true
        cooldownOverlay.translatesAutoresizingMaskIntoConstraints = false
        addSubview(cooldownOverlay)

        cooldownLabel.textColor = .white
        cooldownLabel.textAlignment = .center
        cooldownLabel.numberOfLines = 0
        cooldownLabel.translatesAutoresizingMaskIntoConstraints = false
        cooldownOverlay.addSubview(cooldownLabel)

        NSLayoutConstraint.activate([
            cooldownOverlay.centerXAnchor.constraint(equalTo: centerXAnchor),
            cooldownOverlay.centerYAnchor.constraint(equalTo: centerYAnchor),
            cooldownOverlay.widthAnchor.constraint(greaterThanOrEqualToConstant: 96),
            // ヒントの一文が画面幅いっぱいに広がらないよう上限を設ける。
            cooldownOverlay.widthAnchor.constraint(lessThanOrEqualTo: widthAnchor, multiplier: 0.8),
            cooldownLabel.topAnchor.constraint(equalTo: cooldownOverlay.topAnchor, constant: 6),
            cooldownLabel.bottomAnchor.constraint(equalTo: cooldownOverlay.bottomAnchor, constant: -6),
            cooldownLabel.leadingAnchor.constraint(equalTo: cooldownOverlay.leadingAnchor, constant: 12),
            cooldownLabel.trailingAnchor.constraint(equalTo: cooldownOverlay.trailingAnchor, constant: -12),
        ])
    }

    /// ピンチの認識と倍率ラベル(下端の切り替え行を避けた位置のピル)を用意する。
    private func setupZoom() {
        let pinch = UIPinchGestureRecognizer(target: self, action: #selector(handlePinch(_:)))
        pinch.delegate = self
        addGestureRecognizer(pinch)

        zoomOverlay.backgroundColor = UIColor.black.withAlphaComponent(0.6)
        zoomOverlay.layer.cornerRadius = 14
        zoomOverlay.layer.masksToBounds = true
        zoomOverlay.isHidden = true
        zoomOverlay.isUserInteractionEnabled = false
        zoomOverlay.translatesAutoresizingMaskIntoConstraints = false
        addSubview(zoomOverlay)

        zoomLabel.textColor = .white
        zoomLabel.textAlignment = .center
        zoomLabel.font = .monospacedDigitSystemFont(ofSize: 13, weight: .semibold)
        zoomLabel.translatesAutoresizingMaskIntoConstraints = false
        zoomOverlay.addSubview(zoomLabel)

        NSLayoutConstraint.activate([
            zoomOverlay.centerXAnchor.constraint(equalTo: centerXAnchor),
            zoomOverlay.bottomAnchor.constraint(equalTo: bottomAnchor, constant: -48),
            zoomLabel.topAnchor.constraint(equalTo: zoomOverlay.topAnchor, constant: 6),
            zoomLabel.bottomAnchor.constraint(equalTo: zoomOverlay.bottomAnchor, constant: -6),
            zoomLabel.leadingAnchor.constraint(equalTo: zoomOverlay.leadingAnchor, constant: 12),
            zoomLabel.trailingAnchor.constraint(equalTo: zoomOverlay.trailingAnchor, constant: -12),
        ])
    }

    @objc private func handlePinch(_ pinch: UIPinchGestureRecognizer) {
        switch pinch.state {
        case .began:
            guard isActiveState, zoomLimits != nil else { return }
            pinchStartZoom = displayZoom
            pauseEnclosingScroll()
        case .changed:
            guard isActiveState, let zoomLimits, let pinchStartZoom else { return }
            setDisplayZoom(zoomLimits.clampedDisplayZoom(pinchStartZoom * pinch.scale))
        case .ended, .cancelled, .failed:
            pinchStartZoom = nil
            resumeEnclosingScroll()
        default:
            break
        }
    }

    /// 表示倍率を更新し、ラベルに反映してカメラへ適用する(メインスレッドで呼ぶ)。
    private func setDisplayZoom(_ zoom: CGFloat) {
        guard zoom != displayZoom else { return }
        displayZoom = zoom
        zoomOverlay.isHidden = zoom <= 1
        zoomLabel.text = ScannerZoom.label(forDisplayZoom: zoom)
        zoomLabel.accessibilityLabel = ScannerZoom.accessibilityLabel(forDisplayZoom: zoom)

        // 適用待ちがあれば値の更新だけにして、処理を溜めない。
        if requestedZoomBox.store(zoom) {
            sessionQueue.async { [weak self] in
                self?.applyZoom()
            }
        }
    }

    /// 画面全体がScrollViewのため、ピンチ中は親のパンを止める。
    private func pauseEnclosingScroll() {
        var ancestor = superview
        while let view = ancestor {
            if let scrollView = view as? UIScrollView {
                guard scrollView.panGestureRecognizer.isEnabled else { return }
                scrollView.panGestureRecognizer.isEnabled = false
                pausedScrollView = scrollView
                return
            }
            ancestor = view.superview
        }
    }

    /// pauseEnclosingScrollで止めたパンを戻す(止めていなければ何もしない)。
    fileprivate func resumeEnclosingScroll() {
        pausedScrollView?.panGestureRecognizer.isEnabled = true
        pausedScrollView = nil
    }

    /// クールダウン残り秒数のオーバーレイを表示し、残り時間後に自動で消す(メインスレッドで呼ぶ)。
    private func showCooldownOverlay(remaining: Int) {
        cooldownLabel.attributedText = Self.cooldownText(remaining: remaining, hint: cooldownHint)
        cooldownOverlay.isHidden = false
        hideCooldownOverlayWork?.cancel()
        let work = DispatchWorkItem { [weak self] in
            self?.cooldownOverlay.isHidden = true
        }
        hideCooldownOverlayWork = work
        DispatchQueue.main.asyncAfter(deadline: .now() + Double(remaining) + 0.1, execute: work)
    }

    /// 「あと◯秒」(強調)＋ヒント(小さめ)の2行テキストを組み立てる。ヒントが無ければ1行。
    private static func cooldownText(remaining: Int, hint: String?) -> NSAttributedString {
        let text = NSMutableAttributedString(
            string: "あと\(remaining)秒",
            attributes: [
                .font: UIFont.systemFont(ofSize: 14, weight: .semibold),
                .foregroundColor: UIColor.white,
            ]
        )
        guard let hint, !hint.isEmpty else { return text }

        let paragraph = NSMutableParagraphStyle()
        paragraph.alignment = .center
        paragraph.lineSpacing = 2
        text.append(NSAttributedString(
            string: "\n" + hint,
            attributes: [
                .font: UIFont.systemFont(ofSize: 12, weight: .regular),
                .foregroundColor: UIColor.white.withAlphaComponent(0.85),
                .paragraphStyle: paragraph,
            ]
        ))
        return text
    }

    /// 手入力検索から渡された「あと◯秒」通知を反映する(SwiftUIのupdateUIViewから呼ばれる)。
    /// updateUIViewは無関係な再描画でも呼ばれるため、未表示のidのときだけオーバーレイを出す。
    func applyCooldownNotice(_ notice: ScannerView.CooldownNotice?) {
        guard let notice, notice.id != lastShownCooldownNoticeId else { return }
        lastShownCooldownNoticeId = notice.id
        showCooldownOverlay(remaining: notice.remaining)
    }

    private func setupHighlightLayer() {
        highlightLayer.strokeColor = UIColor.systemGreen.cgColor
        highlightLayer.fillColor = UIColor.clear.cgColor
        highlightLayer.lineWidth = 3
        highlightLayer.isHidden = true
        layer.addSublayer(highlightLayer)

        // セッション起動完了後にrectOfInterestを再計算する。
        // 起動前にmetadataOutputRectConvertedを呼ぶとゼロ矩形が返り、
        // 検出領域が空になってバーコードが一切検出されなくなるため必須。
        NotificationCenter.default.addObserver(
            self,
            selector: #selector(sessionDidStartRunning),
            name: .AVCaptureSessionDidStartRunning,
            object: captureSession
        )
    }

    @objc private func sessionDidStartRunning() {
        DispatchQueue.main.async { [weak self] in
            self?.updateRectOfInterest()
        }
    }

    func startSession() {
        // カメラ権限を明示的にリクエストしてから設定・起動する。
        // (権限確定済みの場合はコールバックが即時に呼ばれる)
        AVCaptureDevice.requestAccess(for: .video) { [weak self] granted in
            // カメラの可否が決まったので、続けて初回のATT要求を行う(許可・拒否どちらでも)。
            Task { @MainActor in await AttPromptController.shared.requestIfNeeded() }
            guard granted, let self else { return }
            self.sessionQueue.async {
                self.configureSessionIfNeeded()
                if !self.captureSession.isRunning {
                    self.captureSession.startRunning()
                }
                self.applyZoom()
            }
        }
    }

    func stopSession() {
        sessionQueue.async { [weak self] in
            guard let self else { return }
            if self.captureSession.isRunning {
                self.captureSession.stopRunning()
            }
        }
    }

    /// 検索タブの表示状態に応じてセッションを開始/停止する。
    /// 状態が変わったときのみ実処理を行い、無駄な再起動を避ける。
    func setActive(_ active: Bool) {
        guard active != isActiveState else { return }
        isActiveState = active
        if active {
            startSession()
        } else {
            // カメラを止めるときは1倍へ戻す(読み取りやOCR切り替えでは戻さない)。
            pinchStartZoom = nil
            resumeEnclosingScroll()
            setDisplayZoom(1)
            stopSession()
        }
    }

    private func configureSessionIfNeeded() {
        guard captureSession.inputs.isEmpty else { return }

        captureSession.beginConfiguration()
        captureSession.sessionPreset = .high

        guard
            let device = makeCaptureDevice(),
            let input = try? AVCaptureDeviceInput(device: device),
            captureSession.canAddInput(input)
        else {
            captureSession.commitConfiguration()
            return
        }
        captureSession.addInput(input)
        configureFocus(for: device)

        // バーコード(EAN-13 + EAN-8。EAN-8は読み取り後に00000付きの13桁へ直して扱う)
        if captureSession.canAddOutput(metadataOutput) {
            captureSession.addOutput(metadataOutput)
            metadataOutput.setMetadataObjectsDelegate(self, queue: DispatchQueue.main)
            configureMetadataObjectTypes()
        }

        // OCR用のビデオフレーム出力(OCRモード時のみ有効化。既定は無効)
        if captureSession.canAddOutput(videoDataOutput) {
            videoDataOutput.videoSettings = [
                kCVPixelBufferPixelFormatTypeKey as String: Int(kCVPixelFormatType_32BGRA),
            ]
            videoDataOutput.alwaysDiscardsLateVideoFrames = true
            captureSession.addOutput(videoDataOutput)
            videoDataOutput.setSampleBufferDelegate(self, queue: videoDataQueue)
        }

        captureSession.commitConfiguration()

        // プリセットの適用で倍率が戻らないよう、構成の確定後に設定する。
        captureDevice = device
        configureAutoSwitching(for: device)
        applyZoom()

        // ピンチで使う上限の情報をメインへ渡す。
        let zoom = makeZoom(for: device)
        DispatchQueue.main.async { [weak self] in
            self?.zoomLimits = zoom
        }

        DispatchQueue.main.async { [weak self] in
            self?.attachPreviewLayerIfNeeded()
            self?.updateRectOfInterest()
        }
    }

    /// 読み取るシンボロジーを設定する。
    private func configureMetadataObjectTypes() {
        metadataOutput.metadataObjectTypes = [.ean13, .ean8].filter {
            metadataOutput.availableMetadataObjectTypes.contains($0)
        }
    }

    /// スキャンに使う背面カメラを選ぶ(上から順に、取得できたもの)。
    ///
    /// ピンチで拡大している間に入力を差し替えずに済むよう、複数のレンズをまとめた仮想デバイスを使う。
    /// - 超広角がオートフォーカスできる機種(ScannerCameraSupport): 3眼 → 超広角+広角 → 広角。
    /// - それ以外(固定焦点の超広角を避ける): 広角+望遠 → 広角。
    /// 設定「カメラの自動切り替え」ではカメラを変えず、1倍の基準の倍率だけを変える(ScannerZoom)。
    /// - オフ(既定): 切り替え倍率のすぐ下にして、1倍は超広角にする。近いバーコードに合焦する。
    ///   30cmほど離すと読みにくい(2026-12-28、iPhone 17 Pro Max実機で超広角固定+2倍のときに確認)。
    /// - オン: 切り替え倍率に合わせ、近くは超広角、離れたら広角へiOSに自動で切り替えさせる。
    private func makeCaptureDevice() -> AVCaptureDevice? {
        let types: [AVCaptureDevice.DeviceType] = ScannerCameraSupport.supportsAutoLensSwitching
            ? [.builtInTripleCamera, .builtInDualWideCamera, .builtInWideAngleCamera]
            : [.builtInDualCamera, .builtInWideAngleCamera]
        for type in types {
            if let device = AVCaptureDevice.default(type, for: .video, position: .back) {
                return device
            }
        }
        return nil
    }

    /// 使用中のカメラと設定から、倍率の計算に使う値を作る(sessionQueue上で呼ぶ)。
    private func makeZoom(for device: AVCaptureDevice) -> ScannerZoom {
        let kind: ScannerCameraKind
        switch device.deviceType {
        case .builtInTripleCamera: kind = .triple
        case .builtInDualWideCamera: kind = .dualWide
        case .builtInDualCamera: kind = .dual
        default: kind = .wide
        }
        return ScannerZoom(
            kind: kind,
            switchOverFactors: device.virtualDeviceSwitchOverVideoZoomFactors.map { CGFloat(truncating: $0) },
            minDeviceFactor: device.minAvailableVideoZoomFactor,
            maxDeviceFactor: device.maxAvailableVideoZoomFactor,
            isAutoLensSwitchingEnabled: isAutoLensSwitchingEnabled
        )
    }

    /// 仮想デバイスでは、どのレンズを使うかの判断をiOSに任せる(sessionQueue上で呼ぶ)。
    private func configureAutoSwitching(for device: AVCaptureDevice) {
        guard device.isVirtualDevice,
              device.primaryConstituentDeviceSwitchingBehavior != .unsupported else { return }
        do {
            try device.lockForConfiguration()
        } catch {
            return
        }
        defer { device.unlockForConfiguration() }

        device.setPrimaryConstituentDeviceSwitchingBehavior(.auto, restrictedSwitchingBehaviorConditions: [])
    }

    /// 最新の表示倍率と設定を、カメラの倍率とピントの範囲に反映する(sessionQueue上で呼ぶ)。
    /// 未構成なら何もしない(構成後とセッション開始時に改めて呼ばれる)。
    private func applyZoom() {
        // 次の適用を積めるように、カメラの有無にかかわらず先に取り出す。
        let requested = requestedZoomBox.take()
        guard let device = captureDevice else { return }
        let zoom = makeZoom(for: device)
        let display = zoom.clampedDisplayZoom(requested)
        do {
            try device.lockForConfiguration()
        } catch {
            return
        }
        defer { device.unlockForConfiguration() }

        device.videoZoomFactor = zoom.deviceFactor(forDisplayZoom: display)

        // 拡大中は遠くにも合わせられるようにする。境目をまたいだときだけ変更する。
        let isZoomed = display > 1
        guard isZoomed != isFocusRangeZoomed else { return }
        isFocusRangeZoomed = isZoomed
        guard device.isAutoFocusRangeRestrictionSupported else { return }
        device.autoFocusRangeRestriction = isZoomed ? AVCaptureDevice.AutoFocusRangeRestriction.none : .near
        // 範囲の変更はfocusModeを設定し直すと反映される(Appleの仕様)。
        if device.isFocusModeSupported(.continuousAutoFocus) {
            device.focusMode = .continuousAutoFocus
        }
    }

    /// バーコードスキャン向けにオートフォーカスを設定する。
    /// 遠景を探しに行かせず(.near)、動画向けの緩慢な合焦(smooth AF)もやめることで、
    /// 近距離の被写体へ素早く確実に合焦させる。
    /// どのカメラにも同じ設定を使う。拡大中のピントの範囲はapplyZoomで変える。
    private func configureFocus(for device: AVCaptureDevice) {
        do {
            try device.lockForConfiguration()
        } catch {
            return
        }
        defer { device.unlockForConfiguration() }

        if device.isFocusModeSupported(.continuousAutoFocus) {
            device.focusMode = .continuousAutoFocus
        }

        // 遠景まで探しに行かせない。バーコードは常に近距離にあるため、探索範囲を絞ると
        // 合焦が速く確実になる。
        if device.isAutoFocusRangeRestrictionSupported {
            device.autoFocusRangeRestriction = .near
        }

        // 既定値は動画撮影向けにゆっくり滑らかに合わせる挙動。スキャン用途では
        // 素早く合焦してほしいため無効化する。
        if device.isSmoothAutoFocusSupported {
            device.isSmoothAutoFocusEnabled = false
        }
    }

    private func attachPreviewLayerIfNeeded() {
        guard previewLayer == nil else { return }
        let layer = AVCaptureVideoPreviewLayer(session: captureSession)
        layer.videoGravity = .resizeAspectFill
        layer.frame = bounds
        self.layer.insertSublayer(layer, at: 0)
        previewLayer = layer
    }

    override func layoutSubviews() {
        super.layoutSubviews()
        previewLayer?.frame = bounds
        updateRectOfInterest()
    }

    /// rectOfInterestはプレビュー座標(0..1, 原点左上、AVFoundation内部表現は入れ替わることに注意)で指定する。
    /// AVCaptureVideoPreviewLayer.metadataOutputRectConverted(fromLayerRect:) を使うことで
    /// UIKit座標のスキャン枠から正しいrectOfInterestへ変換できる。
    private func updateRectOfInterest() {
        // 検出領域は全面(既定値 0,0,1,1)のままにする。
        // 領域を限定する最適化は座標変換のタイミング問題で検出不能を招きやすいため撤去した。
        // (スキャン枠のガイド表示は視覚的な目安としてそのまま残す)
        sessionQueue.async { [weak self] in
            guard let self else { return }
            self.metadataOutput.rectOfInterest = CGRect(x: 0, y: 0, width: 1, height: 1)
        }
    }

    /// スキャン枠(scanRectRatio)を現在のbounds座標系の矩形に変換して返す。
    /// OCR確定時のフォールバック用ハイライト領域として使用する。
    private func scanRectInBounds() -> CGRect {
        CGRect(
            x: bounds.width * scanRectRatio.minX,
            y: bounds.height * scanRectRatio.minY,
            width: bounds.width * scanRectRatio.width,
            height: bounds.height * scanRectRatio.height
        )
    }

    /// Visionの認識テキスト境界ボックスをプレビュー座標(UIKit)へ変換する。
    /// VisionのboundingBoxは正規化(0..1)・原点左下・.rightで起こした「アップライト画像」座標で、
    /// プレビュー(resizeAspectFill)に表示される向きと一致する。よって layerRectConverted は使わず
    /// (内部でランドスケープ→ポートレート回転が入り二重回転になるため)、
    /// aspectFillのスケール・中央クロップを手計算して直接写像する。
    /// - Parameter uprightAspect: アップライト画像の幅/高さ。
    private func previewRect(fromVisionBoundingBox bb: CGRect, uprightAspect: CGFloat) -> CGRect? {
        let viewW = bounds.width
        let viewH = bounds.height
        guard viewW > 0, viewH > 0, uprightAspect > 0 else { return nil }

        // resizeAspectFill: アップライト画像をbounds全体を覆うようスケールし中央寄せ(はみ出しはクロップ)。
        let viewRatio = viewW / viewH
        let dispW: CGFloat
        let dispH: CGFloat
        if uprightAspect > viewRatio {
            // 画像がビューより横長 → 高さ基準で埋め、幅がはみ出す
            dispH = viewH
            dispW = viewH * uprightAspect
        } else {
            // 画像がビューより縦長 → 幅基準で埋め、高さがはみ出す
            dispW = viewW
            dispH = viewW / uprightAspect
        }
        let offsetX = (viewW - dispW) / 2
        let offsetY = (viewH - dispH) / 2

        // Vision(原点左下) → 正規化top-left へY反転
        let nx = bb.minX
        let ny = 1 - bb.maxY

        let rect = CGRect(
            x: nx * dispW + offsetX,
            y: ny * dispH + offsetY,
            width: bb.width * dispW,
            height: bb.height * dispH
        )
        guard rect.width > 0, rect.height > 0,
              rect.origin.x.isFinite, rect.origin.y.isFinite else {
            return nil
        }
        // 細い1行だと枠が薄くなるので、少しだけ外側に広げて見やすくする。
        return rect.insetBy(dx: -6, dy: -6)
    }

    /// 検出したバーコードの枠を緑でハイライトし、一定時間後に消す。
    private func highlight(rect: CGRect) {
        highlightLayer.isHidden = false
        highlightLayer.frame = bounds
        highlightLayer.path = UIBezierPath(roundedRect: rect, cornerRadius: 4).cgPath

        DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { [weak self] in
            self?.highlightLayer.isHidden = true
        }
    }

    /// デデュープを通過したコードをコールバックへ通知する(メインスレッドで呼ぶこと)。
    /// - 直前と同じコードは読まない(別のコードで解除、モード切替でもリセット)
    /// - 1度読み込んだら次の読み込みまでクールダウン
    ///
    /// クールダウンの起点は手入力検索と共有する(SearchCooldownStore)。自前で最終時刻を
    /// 持つと「スキャン直後に手入力」で制限をすり抜けられてしまうため。
    /// ここでは判定だけを行い、時刻の記録(markSearched)は呼び出し先のstartSearchに任せる。
    /// ここで記録してしまうと、直後に呼ぶonScan→startSearchの判定が自分の記録に引っかかり、
    /// スキャンが必ず弾かれてしまう(記録はどの経路でも1箇所に集約する)。
    private func emit(code: String, symbology: AVMetadataObject.ObjectType) {
        if let lastCode, lastCode == code {
            return
        }
        let remaining = SearchCooldownStore.shared.remainingSeconds(cooldown: emitCooldown)
        if remaining > 0 {
            // クールダウン中に別コードを読み取ろうとした → 残り秒数を表示(無反応で故障に見えるのを防ぐ)。
            showCooldownOverlay(remaining: remaining)
            return
        }
        lastCode = code
        // 読み取り成立時はオーバーレイを消す。
        cooldownOverlay.isHidden = true
        hideCooldownOverlayWork?.cancel()

        // 設定「バイブレーション(スキャン時)」でON/OFFできる。利益アラートの振動とは別設定。
        if SettingsStore.shared.scanSuccessHapticsEnabled {
            let feedback = UINotificationFeedbackGenerator()
            feedback.notificationOccurred(.success)
        }

        onScan?(ScannedBarcode(code: code, symbology: symbology))
    }
}

// MARK: - UIGestureRecognizerDelegate (ピンチ)

extension ScannerContainerView: UIGestureRecognizerDelegate {
    /// 親のScrollViewのパンが先に始まっていてもピンチを認識できるようにする。
    func gestureRecognizer(
        _ gestureRecognizer: UIGestureRecognizer,
        shouldRecognizeSimultaneouslyWith otherGestureRecognizer: UIGestureRecognizer
    ) -> Bool {
        true
    }
}

// MARK: - AVCaptureMetadataOutputObjectsDelegate (バーコードモード)

extension ScannerContainerView: AVCaptureMetadataOutputObjectsDelegate {
    func metadataOutput(
        _ output: AVCaptureMetadataOutput,
        didOutput metadataObjects: [AVMetadataObject],
        from connection: AVCaptureConnection
    ) {
        // OCRモード中はバーコード検出を完全に無視する
        guard !isOCRMode else { return }
        guard let previewLayer else { return }

        for metadataObject in metadataObjects {
            guard
                let readableObject = metadataObject as? AVMetadataMachineReadableCodeObject,
                let stringValue = readableObject.stringValue,
                !stringValue.isEmpty
            else {
                continue
            }

            // 192/191始まりのコード(日本図書コード2段目)はここで無視する。
            // ハイライトもコールバックも行わない。
            if stringValue.hasPrefix("192") || stringValue.hasPrefix("191") {
                continue
            }

            // 8桁(EAN-8)はチェックデジット検証のうえ13桁へ直し、以降(履歴・キャッシュ・サーバー)は
            // すべて13桁として扱う。不正な8桁(誤読)はハイライトもせず捨てる。
            let code: String
            let symbology: AVMetadataObject.ObjectType
            if readableObject.type == .ean8 {
                guard let normalized = ProductCodeNormalizer.normalizeToEan13(stringValue) else { continue }
                code = normalized
                symbology = .ean13
            } else {
                code = stringValue
                symbology = readableObject.type
            }

            // 検出枠をプレビュー座標系(UIKit座標)へ変換してハイライト
            if let transformed = previewLayer.transformedMetadataObject(for: readableObject) {
                highlight(rect: transformed.bounds)
            }

            emit(code: code, symbology: symbology)
        }
    }
}

// MARK: - AVCaptureVideoDataOutputSampleBufferDelegate (OCRモード)

extension ScannerContainerView: AVCaptureVideoDataOutputSampleBufferDelegate {
    func captureOutput(
        _ output: AVCaptureOutput,
        didOutput sampleBuffer: CMSampleBuffer,
        from connection: AVCaptureConnection
    ) {
        // videoDataQueue上で呼ばれる
        guard isOCRMode else { return }

        let now = Date()
        guard now.timeIntervalSince(lastOCRRequestTime) >= ocrThrottleInterval else { return }
        guard !isProcessingOCR else { return }
        guard let pixelBuffer = CMSampleBufferGetImageBuffer(sampleBuffer) else { return }

        lastOCRRequestTime = now
        isProcessingOCR = true

        // アップライト画像(.right起こし)のアスペクト比を更新。緑枠の座標変換に使う。
        let bufW = CVPixelBufferGetWidth(pixelBuffer)
        let bufH = CVPixelBufferGetHeight(pixelBuffer)
        if bufW > 0, bufH > 0 {
            lastUprightAspect = CGFloat(bufH) / CGFloat(bufW)
        }

        // VNImageRequestHandler.perform(_:)は同期実行のため、この完了ハンドラは
        // perform呼び出しと同じスレッド(videoDataQueue)上で呼ばれる。
        // そのためisProcessingOCRへの読み書きはvideoDataQueueに閉じており競合しない。
        let request = VNRecognizeTextRequest { [weak self] request, error in
            defer { self?.isProcessingOCR = false }
            guard let self else { return }
            guard error == nil,
                  let observations = request.results as? [VNRecognizedTextObservation]
            else {
                return
            }
            self.handleOCRObservations(observations)
        }
        // regionOfInterestは指定しない(全面認識)。
        // プレビュー座標→画像座標の変換はresizeAspectFill+回転が絡み誤りやすく、
        // 誤った領域指定は「何も認識されない」原因になる。
        // 誤読はISBN/JANの正規表現+チェックデジット検証で弾けるため全面認識で問題ない。
        request.recognitionLevel = .accurate
        request.usesLanguageCorrection = false

        // 縦持ち・背面カメラでのCMSampleBuffer→VNImageRequestHandlerの向きは.right。
        let handler = VNImageRequestHandler(cvPixelBuffer: pixelBuffer, orientation: .right, options: [:])
        do {
            try handler.perform([request])
        } catch {
            isProcessingOCR = false
        }
    }

    private func handleOCRObservations(_ observations: [VNRecognizedTextObservation]) {
        for observation in observations {
            guard let candidate = observation.topCandidates(1).first else { continue }
            if let code = Self.extractCode(fromRaw: candidate.string) {
                // 認識したISBN/JANを含むテキスト行の境界ボックス(Vision座標)と、
                // 変換に必要なアップライト画像アスペクト比を控えておく(どちらもvideoDataQueue上で読む)。
                let boundingBox = observation.boundingBox
                let aspect = lastUprightAspect
                DispatchQueue.main.async { [weak self] in
                    guard let self else { return }
                    // バーコードモードと同様に、OCRで確定したコードのテキストを緑枠で囲む。
                    // 変換に失敗した場合のみスキャン領域全体にフォールバックする。
                    let rect = self.previewRect(fromVisionBoundingBox: boundingBox, uprightAspect: aspect)
                        ?? self.scanRectInBounds()
                    self.highlight(rect: rect)
                    self.emit(code: code, symbology: .ean13)
                }
                return
            }
        }
    }

    /// OCRテキストからISBN/JANを抽出する。判定ロジックは UIKit 非依存の
    /// OcrCodeExtractor に切り出してある(swiftc 単体テストで検証するため)。
    static func extractCode(fromRaw raw: String) -> String? {
        OcrCodeExtractor.extractCode(fromRaw: raw)
    }
}

/// 複数スレッドから読み書きされるBoolを安全に受け渡すための小さなラッパー。
final class BoolBox {
    private let lock = NSLock()
    private var _value: Bool

    init(_ initial: Bool) {
        _value = initial
    }

    var value: Bool {
        get {
            lock.lock()
            defer { lock.unlock() }
            return _value
        }
        set {
            lock.lock()
            _value = newValue
            lock.unlock()
        }
    }
}

/// メインスレッドから最新の表示倍率だけをsessionQueueへ渡すためのロック付きの箱。
final class LatestZoomBox {
    private let lock = NSLock()
    private var value: CGFloat = 1
    private var isPending = false

    /// 値を更新する。適用の処理を新しく積む必要があるときだけtrue。
    func store(_ newValue: CGFloat) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        value = newValue
        guard !isPending else { return false }
        isPending = true
        return true
    }

    /// 最新の値を読み、次の適用を積めるようにする。
    func take() -> CGFloat {
        lock.lock()
        defer { lock.unlock() }
        isPending = false
        return value
    }
}
