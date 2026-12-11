// アプリのアイコン(adaptive icon の前景・Play ストア用 512px・確認用の見本)を、iOS のアイコン画像から作る。
// 使い方: xcrun swift android/scripts/make_icon.swift <元画像> <res のパス> <design/android のパス> <見本の出力先>
// 例: xcrun swift android/scripts/make_icon.swift ios/BarcodeSedori/Assets.xcassets/AppIcon.appiconset/AppIcon1024.png \
//       android/app/src/main/res design/android <見本を置くフォルダ>
// 追加の導入は不要(CoreGraphics と ImageIO だけ)。背景のグラデーションの2色を標準出力に出す
// (`res/drawable/ic_launcher_background.xml` の色はこの値に合わせる)。
import Foundation
import CoreGraphics
import ImageIO
import UniformTypeIdentifiers

// 元画像の虫眼鏡(オレンジの輪)を切り抜く円。中心は画像の中央。輪の外側の縁が切れない最小の値(輪の外縁は中心から約 465px まで)。
let cropRadius: CGFloat = 468
let featherWidth: CGFloat = 2          // 円の縁を透明へなめらかに落とす幅(元画像の px)
// 背景の色を採る画素(輪の外・角丸の内側の地の青)
let startPixel = (x: 150, y: 150)
let endPixel = (x: 874, y: 874)

guard CommandLine.arguments.count == 5 else {
    FileHandle.standardError.write(Data("使い方: xcrun swift make_icon.swift <元画像> <res のパス> <design/android のパス> <見本の出力先>\n".utf8))
    exit(2)
}
let srcPath = CommandLine.arguments[1]
let resDir = CommandLine.arguments[2]
let designDir = CommandLine.arguments[3]
let previewDir = CommandLine.arguments[4]
let sRGB = CGColorSpace(name: CGColorSpace.sRGB)!

func fail(_ message: String) -> Never {
    FileHandle.standardError.write(Data((message + "\n").utf8))
    exit(1)
}

func makeContext(_ w: Int, _ h: Int) -> CGContext {
    let ctx = CGContext(data: nil, width: w, height: h, bitsPerComponent: 8, bytesPerRow: 0, space: sRGB,
                        bitmapInfo: CGImageAlphaInfo.premultipliedLast.rawValue)!
    ctx.interpolationQuality = .high
    ctx.setShouldAntialias(true)
    return ctx
}

func writePNG(_ image: CGImage, to path: String) {
    let url = URL(fileURLWithPath: path)
    try? FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    guard let dest = CGImageDestinationCreateWithURL(url as CFURL, UTType.png.identifier as CFString, 1, nil) else { fail("書き出せません: \(path)") }
    CGImageDestinationAddImage(dest, image, nil)
    if !CGImageDestinationFinalize(dest) { fail("書き出せません: \(path)") }
}

// 元画像を sRGB の RGBA で読み込む
guard let src = CGImageSourceCreateWithURL(URL(fileURLWithPath: srcPath) as CFURL, nil),
      let srcImage = CGImageSourceCreateImageAtIndex(src, 0, nil) else { fail("元画像を開けません: \(srcPath)") }
let sw = srcImage.width, sh = srcImage.height
guard sw == 1024, sh == 1024 else { fail("元画像は 1024x1024 の想定です(\(sw)x\(sh))") }
let srcCtx = makeContext(sw, sh)
srcCtx.draw(srcImage, in: CGRect(x: 0, y: 0, width: sw, height: sh))
let srcData = srcCtx.data!.assumingMemoryBound(to: UInt8.self)
let srcRow = srcCtx.bytesPerRow

func pixel(_ x: Int, _ y: Int) -> (r: CGFloat, g: CGFloat, b: CGFloat) {   // y は上から数える
    let i = y * srcRow + x * 4
    return (CGFloat(srcData[i]) / 255, CGFloat(srcData[i + 1]) / 255, CGFloat(srcData[i + 2]) / 255)
}
let startColor = pixel(startPixel.x, startPixel.y)
let endColor = pixel(endPixel.x, endPixel.y)
func hex(_ c: (r: CGFloat, g: CGFloat, b: CGFloat)) -> String {
    String(format: "#%02X%02X%02X", Int((c.r * 255).rounded()), Int((c.g * 255).rounded()), Int((c.b * 255).rounded()))
}

// 円の内側だけを残した虫眼鏡(円の外は完全に透明、縁は featherWidth 幅でなめらかに)
let diameter = Int(cropRadius * 2)
let lensCtx = makeContext(diameter, diameter)
let origin = CGPoint(x: 512 - cropRadius, y: 512 - cropRadius)   // 元画像の左上基準
lensCtx.draw(srcImage, in: CGRect(x: -origin.x, y: -(CGFloat(sh) - origin.y - CGFloat(diameter)), width: CGFloat(sw), height: CGFloat(sh)))
do {   // 縁のマスク: 画素ごとに中心からの距離でアルファを掛ける
    let data = lensCtx.data!.assumingMemoryBound(to: UInt8.self)
    let row = lensCtx.bytesPerRow
    let c = CGFloat(diameter) / 2
    for y in 0..<diameter {
        for x in 0..<diameter {
            let d = hypot(CGFloat(x) + 0.5 - c, CGFloat(y) + 0.5 - c)
            let a = max(0, min(1, (cropRadius - d) / featherWidth))
            let i = y * row + x * 4
            for k in 0..<4 { data[i + k] = UInt8((CGFloat(data[i + k]) * a).rounded()) }   // premultiplied
        }
    }
}
let lens = lensCtx.makeImage()!

func drawGradient(_ ctx: CGContext, _ w: CGFloat, _ h: CGFloat) {
    let colors = [CGColor(colorSpace: sRGB, components: [startColor.r, startColor.g, startColor.b, 1])!,
                  CGColor(colorSpace: sRGB, components: [endColor.r, endColor.g, endColor.b, 1])!] as CFArray
    let gradient = CGGradient(colorsSpace: sRGB, colors: colors, locations: [0, 1])!
    ctx.drawLinearGradient(gradient, start: CGPoint(x: 0, y: h), end: CGPoint(x: w, y: 0), options: [])   // 左上 → 右下
}

func drawLens(_ ctx: CGContext, center: CGPoint, size: CGFloat) {
    ctx.draw(lens, in: CGRect(x: center.x - size / 2, y: center.y - size / 2, width: size, height: size))
}

// 前景(108dp の画布の中央に直径 64dp)
let foregroundSizes = [("mdpi", 1), ("hdpi", 1.5), ("xhdpi", 2), ("xxhdpi", 3), ("xxxhdpi", 4)] as [(String, CGFloat)]
for (name, density) in foregroundSizes {
    let canvas = Int(108 * density)
    let ctx = makeContext(canvas, canvas)
    drawLens(ctx, center: CGPoint(x: CGFloat(canvas) / 2, y: CGFloat(canvas) / 2), size: 64 * density)
    writePNG(ctx.makeImage()!, to: "\(resDir)/mipmap-\(name)/ic_launcher_foreground.png")
}

// Play ストア用 512px(グラデーションを全面に、虫眼鏡は直径 448px。角丸も影も付けない)
do {
    let ctx = makeContext(512, 512)
    drawGradient(ctx, 512, 512)
    drawLens(ctx, center: CGPoint(x: 256, y: 256), size: 448)
    writePNG(ctx.makeImage()!, to: "\(designDir)/play-icon-512.png")
}

// 見本(432px 基準 = 4 倍密度の 108dp): 背景 + 前景を重ね、マスクの形で切り抜く
func composite(_ mask: (CGContext) -> Void) -> CGImage {
    let size = 432
    let ctx = makeContext(size, size)
    ctx.setFillColor(CGColor(colorSpace: sRGB, components: [0.85, 0.85, 0.85, 1])!)   // 見本の台紙(マスクの外)
    ctx.fill(CGRect(x: 0, y: 0, width: size, height: size))
    ctx.saveGState()
    mask(ctx)
    drawGradient(ctx, CGFloat(size), CGFloat(size))
    drawLens(ctx, center: CGPoint(x: 216, y: 216), size: 256)
    ctx.restoreGState()
    return ctx.makeImage()!
}
let masked: CGRect = CGRect(x: 72, y: 72, width: 288, height: 288)   // 72dp 相当
writePNG(composite { $0.addEllipse(in: masked); $0.clip() }, to: "\(previewDir)/icon-preview-circle.png")
writePNG(composite { $0.addPath(CGPath(roundedRect: masked, cornerWidth: 48, cornerHeight: 48, transform: nil)); $0.clip() },
         to: "\(previewDir)/icon-preview-rounded.png")
writePNG(composite { $0.clip(to: CGRect(x: 0, y: 0, width: 432, height: 432)) }, to: "\(previewDir)/icon-preview-full.png")

print("背景のグラデーション(左上→右下): start=\(hex(startColor)) end=\(hex(endColor))  (画素 \(startPixel) / \(endPixel))")
print("切り抜きの半径: \(cropRadius)")
