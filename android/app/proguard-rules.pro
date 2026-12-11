# リリースビルド用の追加ルール。必要になった時点で書き足す。

# ML Kit は起動時に、ComponentRegistrar の実装クラスをリフレクション(引数なしコンストラクタ)で作る。
# R8 がそのコンストラクタを取り除くと NoSuchMethodException になり、BarcodeScanning.getClient が
# null 参照で落ちる(2026-12-10、-PminifyDebug の縮小版で確認)。実装クラスのコンストラクタだけを残す。
-keep class * implements com.google.firebase.components.ComponentRegistrar {
    <init>();
}

# Play のアプリ内レビュー(com.google.android.play:review-ktx の ReviewManagerKtxKt)が、実行時に使われない注釈クラス
# NoNullnessRewrite(play-services-basement 側にあり、リリースの classpath に無い)を参照している。注釈なので実行時には
# 参照されない。R8 の missing_rules.txt が提案した1行をそのまま使う。Play Billing(billing-ktx)由来ではない
# (2026-12-10、billing の追加前の HEAD でも同じエラーを再現して確認)。
-dontwarn com.google.android.gms.common.annotation.NoNullnessRewrite

# 確認記録(2026-12-10)
# ・./gradlew assembleRelease 成功。mapping.txt に SearchResult$$serializer が2件、CodeTypeSerializer が2件(どちらも1以上)。
# ・リリース APK(デバッグ鍵で署名した写し)を機内モードのエミュレータで起動し、30 秒待って4タブを切り替えた。
#   logcat に FATAL EXCEPTION / SerializationException / ClassNotFoundException / NoSuchMethod なし。起動は成功。
# ・縮小したデバッグ版(-PminifyDebug)を偽サーバーに向けて、検索・結果カード・グラフ・履歴・商品詳細・
#   リンクボタン設定・告知・カメラ(ScanAnalyzer のログが流れる)を確認。上の ML Kit の keep はこの確認で見つかった。
# ・16KB ページ: arm64-v8a と x86_64 の .so は LOAD セグメントが 16384 揃い、zipalign -c -P 16 -v 4 も成功。
#   32bit(armeabi-v7a・x86)の libbarhopper_v3.so と libmlkit_google_ocr_pipeline.so は LOAD が 4096 整列(32bit は 16KB ページの端末の対象外)。
# 確認記録(2026-12-11、段階4b の仕上げ)
# ・縮小したデバッグ版(-PminifyDebug)を偽サーバーに向け、新しく入れた状態から、偽の購入 → 偽の連携 → 検索の出品制限バッジ
#   → 仕入れフォーム(手数料見積り・出品制限)→ 保存 → 履歴から追加 → 編集 → CSV → 一括出品 → 出品済みタブまで通した。
#   アプリを終了して開き直しても、仕入れリスト(items.json)・SKU フォーマット(自由文字)・送料のプリセット・仕入先が読め、
#   出品系の型(手数料見積り・出品制限・出品の要求と応答)も読めた。logcat に FATAL / SerializationException /
#   ClassNotFoundException / NoSuchMethod は無し。段階4b で追加した keep は無い。
# 確認記録(2026-12-11、段階5 Task 1)
# ・段階3 で課金・広告の SDK を足したあとのリリース APK(デバッグ鍵で署名した確認用)で再確認。zipalign -c -P 16 -v 4 は成功。
#   arm64-v8a と x86_64 の .so 6 本ずつ(objdump -p の LOAD)はすべて align 2**14(16384)。32bit は対象外。
#   期限: 2027-02-01 以降、16KB に対応していない更新は出せない。
