# Android版 段階5: 公開準備(署名付き AAB・アイコン・Android 8 と復元の確認・依頼者向け手順書) Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Android 版を「依頼者が Google Play の内部テストへ上げ、実機で確認を始められる状態」にする。署名付き AAB をコマンド1つで作れ、アプリのアイコンがあり、対応下限の Android 8 とバックアップからの復元で壊れないことを確かめ、依頼者が行う作業と確認を1つの手順書にまとめる。

**Architecture:** アプリの動きは変えない。変えるのはビルド設定(`android/app/build.gradle.kts`)、資源(アイコン)、マニフェストの2属性、文書だけ。ストア用のビルド(`bundleRelease`)だけに「鍵と ID が揃っていなければ止める」検査を足し、ふだんの `assembleRelease`(コミット前の確認)は今までどおり鍵なしで通す。アイコンは iOS の `AppIcon1024.png` から、この Mac に入っている Swift(CoreGraphics)のスクリプトで作り直せる形にする。

**Tech Stack:** 段階4b までのものだけ。**新しいライブラリ・依存は無い。** 画像の加工は `xcrun swift`(Xcode 付属。導入済み)。新しく取得するものは Android 8 のシステムイメージ1つ(Task 3。**依頼者の許可が要る**)。

**Spec:** `docs/superpowers/specs/2026-12-09-android-version-design.md`(2章のゴール3、3章、4.2、7章、8章の段階5、8.1・8.4・8.5・8.6・8.7・8.8 の「段階5」の項、9章、10章、この計画と同時に足した 8.9)

**略記:** `A` = `android`、`P` = `android/app/src/main/kotlin/jp/sellira/sellerlens`、`RES` = `android/app/src/main/res`、`IOS` = `ios/BarcodeSedori`、`FS` = `android/scripts/fake_server.py`、`W` = この計画の作業フォルダ(`.superpowers/sdd/2026-12-11-android-stage5-release-prep/`。git 管理外)、`W4b` = `.superpowers/sdd/2026-12-11-android-stage4b-purchase-listing/`。

## この計画で新しく足す設定項目(必要性・代替・コスト)

`android/local.properties`(git 管理外)に、署名用の4項目 `release.storeFile` / `release.storePassword` / `release.keyAlias` / `release.keyPassword` を足す。

- **必要性:** 設計書のゴール3(署名付き AAB をコマンド1つで作れる)。Google Play は、定期購入の商品を作る前に、課金ライブラリ入りのビルドをどれかのトラックへ上げることを求める(2026-12-11、developer.android.com/google/play/billing/getting-ready で確認)。署名付きの AAB が無いと、依頼者の作業が最初の一歩で止まる。
- **代替:** (a) 環境変数で渡す — ビルドのたびに設定が要り、打ち間違えると署名なしで通る。(b) `keystore.properties` を別に作る — 秘密の置き場所が2つになる。すでに `admob.appId`・`posthog.apiKey` が `local.properties` にあるので、同じ1か所に置く。
- **コスト:** パスワードが平文でこの Mac のディスクに載る(git には入らない)。やめるときは4行を消すだけで、`assembleRelease` は署名なしに戻る。

## Global Constraints

- 返答・報告・コミットメッセージ・文書は日本語。コミットメッセージの末尾に `Co-Authored-By: Claude Sonnet 5.5 <noreply@anthropic.com>`。push 済みの履歴を書き換えない。
- `ios/` と `server/` を編集しない(読むのは可。ただし `IOS/Sources/API/APIClient.swift` は冒頭 4〜60 行以外を開かない、`IOS/Sources/Store/Analytics.swift` は開かない)。`CLAUDE.md`・`.claude/` に触れない。
- `git stash` を使わない。リポジトリの外にファイルを置かない(例外: Task 2 の Swift の一時出力は `W` の中)。ブランチを切り替えない。コミットは `git add <パス…> && git commit -m "…" -- <同じパス…>`。`design/appstore-screenshots/phone_alert.png` の削除(未コミット)には触れない。コミットのたびに `git push origin main`(拒否されたら `git pull --rebase origin main`)。
- **秘密値を書かない・写さない・出さない。** 署名のパスワード、AdMob の本番の ID、PostHog のキー、管理トークン、サービスアカウントの鍵。ビルドのエラー文言・ログ・文書に出してよいのは**項目の名前だけ**。
- **鍵を作らない。** 使ってよい鍵は `~/.android/debug.keystore` だけ(Task 1 の確認用)。アップロード鍵を作るのは依頼者。
- `android/local.properties` は今は存在しない。**タスクの開始時に存在したら、何も変えずに止まって報告する**(依頼者が書いた本物の値がある)。Task 1 だけが、確認のために一時的に作り、同じタスクの中で必ず消す。
- サーバーをデプロイしない(`wrangler deploy`・`wrangler secret put`・KV の変更をしない)。本番へ送ってよいのは `GET /health` だけ。実際の検索・購入・出品・Amazon の認可画面を本番へ送らない。
- エミュレータ: すべての起動に `--es debugServerUrl http://10.0.2.2:8787` を付ける(`pm clear`・再インストール・`connectedDebugAndroidTest` の後は接続先が本番に戻る)。本番の URL を `debugServerUrl` に渡さない。リリース版は機内モードでしか起動しない。広告は Google 公式のテスト用 ID だけ。テスト広告のバナーは押さない。
- エミュレータの Chrome が初回画面を出したら、同意・ログインせず、README の代替手順(`curl`)で確かめる。このアプリ以外のアプリのデータを消さない・設定を変えない。**例外として、自分が起動したエミュレータのバックアップの設定(`bmgr`)は Task 3 で変えてよい**(終わったら元の transport に戻す)。
- ファイルの取得(ダウンロード)と、ライセンス・規約への同意は、依頼者の許可が要る。許可があるのは Task 3 のシステムイメージ1つだけ。それ以外の取得や、新しいライセンスの同意画面が出たら、止まって報告する。
- 検出したコード・ASIN・価格・購入トークン・連携トークン・端末識別子・利用者の仕入れデータを、ログ・報告・コミットメッセージ・スクリーンショットの説明に書かない。
- 確認コマンド(各タスクの最後): `cd android && source scripts/env.sh && ./gradlew testDebugUnitTest assembleDebug assembleRelease lint -q`。単体テストは 1000 件・失敗 0(このタスク群は単体テストを増やさない。減っていたら報告)。lint の既知の指摘は Task 2 の前は 2 件(`MissingApplicationIcon`・`GradleDependency`)、Task 2 のあとは 1 件(`GradleDependency`)。
- エミュレータ上のテスト(`connectedDebugAndroidTest`)は、成功表示でも 0 件のことがある。`app/build/outputs/androidTest-results/` の結果 XML で件数を確かめる。
- アプリの動きを変える修正が必要だと分かったら、実装せずに報告する(この計画はアプリの動きを変えない。例外は Task 4 Step 2 の、画面の文言だけの直し)。
- 新しい機能・文言・設定を足したら、同じコミットで `README.md` の「## 実装履歴」の先頭に日付つき1〜2行を足し、内容が変わった節も直す。`git diff -- README.md` が自分の追記だけであることを確かめる(別のセッションが同じファイルを編集している)。

## Review Focus

1. **鍵や ID が欠けたままストア用のビルドが通る。** `admob.appId` が空、Google のテスト用 ID のまま、`posthog.apiKey` が空、署名の項目が1つだけ欠けている — どれでも `bundleRelease` は止まり、欠けている項目の名前を全部並べるべき。→ Task 1 Step 4 の6通り。
2. **秘密値がビルドの出力に出る。** 止めるときの文言、`--info` のログ、生成される `BuildConfig` 以外の場所に、パスワードやキーの値が出てはいけない。→ Task 1 Step 6。
3. **鍵ファイルがリポジトリに入る。** `release.storeFile` がリポジトリの中を指していたら(拡張子が `.jks`・`.keystore` 以外だと git に入りうる)止めるべき。→ Task 1 Step 4。
4. **アイコンが欠ける・黒い角が出る。** 元の画像は角丸の外が黒い。丸・角丸四角のマスクでも、マスクなしの全体でも、虫眼鏡の輪が切れず、黒が見えないこと。→ Task 2 Step 4 の見本3枚。
5. **Android 8 で落ちる。** 新しい API だけを呼んでいる箇所があると、対応下限の端末で起動時や特定の画面で落ちる(今まで API 36 でしか動かしていない)。→ Task 3 Step 3〜4。
6. **復元後に、鍵の無い暗号化データが残る。** バックアップに `secure_store.xml` や `device.xml` が入ると、復元先で復号できない値や、別の端末と同じ識別子が残る。→ Task 3 Step 6。

## この計画でやらないこと(決めた理由つき)

- **ストアの掲載文・スクリーンショット・フィーチャー画像の作成、プライバシーポリシーのサイト更新。** 設計書の非ゴール(アプリ完成後の別作業)。手順書に「要るもの」と下書きだけを書く。
- **サーバーのデプロイ、実機での確認、本番での実検索。** 依頼者の作業と承認が要る。R8 で縮小した版での実検索1回(8.1)は、内部テスト版を実機で使う確認と同じなので、手順書の実機確認に含める(エミュレータから本番へ検索を送らない)。
- **タブのアイコン用ライブラリ(`material-icons-extended`)の置き換え(8.1 の検討事項)。** 置き換えない。使っているのは 36 種類・27 ファイルで、R8 が使わない分を落とすので配布サイズに影響しない。版は Compose の BOM が決めている。置き換えは見た目の差分を全画面で確かめ直す作業になる。誤っていた場合の代償: BOM がこのライブラリを外したとき、版を明示する1行が要る。
- **依存の版上げ(`androidx.core` ほか)。** 上げない。公開前に版を動かすと、全画面の確認がやり直しになる。lint の `GradleDependency` 1件は残る。
- **`targetSdk` 37。** 上げない。新規アプリの要件は 36(2026-08-31 から。確認済み)。37 の期限日は公式ページに載っていない(前例どおりなら 2027-08-31 = 推測)。手順書に「2027 年春に再確認」と書く。
- **テーマ付きアイコン用の単色の層(monochrome)。** 入れない。任意の機能で、写真調の元画像から単色の形を機械的に作れない。
- **EEA 向けの同意画面(UMP)、購読の通知(RTDN)。** 設計書の非ゴール。
- **持ち越しの小さな不具合の修正。** 次のものは直さない。どれも、まれなタイミングでだけ起き、データを失わず、お金の動きに関わらない(一覧は `W4b/progress.md` と前の段階の台帳):
  - Keepa 連携画面で、保存中に閉じると次に開いたとき「保存しました」が出うる / Pro でなくなって閉じるとき説明が無い(8.7)。
  - 「連携して送ったか」の控えが送信側の判断と完全には同じでない(案内が1行余分に出るだけ。8.7)。
  - 履歴の読み込みがディスクのエラーで失敗すると、開いている詳細と選択が閉じる(段階1。読めないチャンクは上書きされないことを `HistoryChunkStorage.append` で確認済み = 履歴は消えない)。
  - 「出品済み」タブで選んで出品すると「成功0件・失敗0件」、重複防止を切→入にしたときの詰まり、ほか `W4b/progress.md` の deferred。
  - iOS と同じにした既知の弱点(8.7)は、直すなら iOS と同時。手順書の「依頼者が決めること」に載せる。

---

### Task 1: 署名付き AAB と、ストア用ビルドの検査

**Files:**
- Modify: `A/app/build.gradle.kts`
- Modify: `A/app/proguard-rules.pro`(確認記録のコメントを足すだけ)
- Modify: `README.md`(「### Android アプリ」の `local.properties` の説明、`assembleRelease` の「署名なし」の説明、「## リリース手順」に Android の小節、「## 実装履歴」)

**Interfaces:**
- Produces(Task 4 の手順書が項目名とコマンドを参照する):
  - `local.properties` の項目 `release.storeFile`(絶対パス)、`release.storePassword`、`release.keyAlias`、`release.keyPassword`。
  - コマンド `cd android && source scripts/env.sh && ./gradlew bundleRelease`、成果物 `android/app/build/outputs/bundle/release/app-release.aab`。
  - 4項目が揃っているとき、`assembleRelease` の成果物は `app-release.apk`(署名あり)。揃っていないときは今までどおり `app-release-unsigned.apk`。

- [ ] **Step 1: 開始時の確認**

`android/local.properties` が存在しないこと、`git status --short` が ` D design/appstore-screenshots/phone_alert.png` だけであることを確かめる。`local.properties` があれば止まって報告する。

- [ ] **Step 2: `build.gradle.kts` に署名の設定を足す**

```kotlin
/** local.properties の署名4項目。1つでも空なら null(= 署名しない)。 */
data class ReleaseSigning(val storeFile: File, val storePassword: String, val keyAlias: String, val keyPassword: String)
fun releaseSigning(): ReleaseSigning?
```

`android { signingConfigs { create("release") { … } } }` は `releaseSigning()` が null でないときだけ作り、`buildTypes.release.signingConfig` に入れる。null のときは今と同じ(署名なし)。`debug` には触れない。

- [ ] **Step 3: ストア用ビルドの検査を足す**

```kotlin
/** bundleRelease を止める理由。項目の名前だけを含み、値・パスを含まない。空なら問題なし。 */
fun storeBuildProblems(): List<String>
```

返す文言(順番もこのとおり。該当するものを全部返す):

| 条件 | 文言 |
|---|---|
| `admob.appId` が空 | `admob.appId が未設定です` |
| `admob.appId` が `ADMOB_TEST_APP_ID` と同じ | `admob.appId が Google のテスト用 ID のままです` |
| `posthog.apiKey` が空 | `posthog.apiKey が未設定です` |
| `release.storeFile` が空 | `release.storeFile が未設定です` |
| `release.storePassword` が空 | `release.storePassword が未設定です` |
| `release.keyAlias` が空 | `release.keyAlias が未設定です` |
| `release.keyPassword` が空 | `release.keyPassword が未設定です` |
| `release.storeFile` が空でなく、絶対パスでない | `release.storeFile は絶対パスで書いてください` |
| 絶対パスで、ファイルが無い | `release.storeFile のファイルが見つかりません` |
| 絶対パスで、正規化したパスがリポジトリ(`rootProject.projectDir.parentFile` の正規化したパス)の中 | `release.storeFile がリポジトリの中にあります(鍵はリポジトリの外に置いてください)` |

既存の `gradle.taskGraph.whenReady` の中で、このプロジェクトの `bundleRelease` が含まれ、`storeBuildProblems()` が空でなければ、次の文言の `GradleException` を投げる。既存の `assembleRelease`・`bundleRelease` 向けの警告1行(`admob.appId` が空)は、`assembleRelease` のために残す。

```
ストア用のビルド(bundleRelease)を中止しました。android/local.properties を確認してください:
・<文言1>
・<文言2>
手順は docs/android-release-guide.md の「2. ビルドの準備」を参照。
```

`releaseSigning()` は、`storeBuildProblems()` の判定と食い違わないこと(相対パスやリポジトリの中の鍵でも、`assembleRelease` は4項目が埋まっていれば署名する。止めるのは `bundleRelease` だけ)。

- [ ] **Step 4: 止まることを確かめる(6通り)**

`local.properties` を一時的に作って確かめ、**各回のあとで内容を次の形に書き換え、最後に必ずファイルを消す**。値は下の確認用のものだけを使う(本物の値を書かない)。

確認用の値: `admob.appId=ca-app-pub-0000000000000000~0000000000`、`posthog.apiKey=phc_build_check_only`、`release.storeFile=<ホームの絶対パス>/.android/debug.keystore`、`release.storePassword=android`、`release.keyAlias=androiddebugkey`、`release.keyPassword=android`(デバッグ鍵の公開されている既定値)。

| # | `local.properties` | `./gradlew bundleRelease -q` の期待 |
|---|---|---|
| 1 | 無し | 失敗。文言に 6 行(`admob.appId が未設定`、`posthog.apiKey が未設定`、`release.*` の4つ) |
| 2 | 確認用の値すべて。ただし `admob.appId` を `ADMOB_TEST_APP_ID` の値に | 失敗。`テスト用 ID のままです` の1行だけ |
| 3 | 確認用の値すべて。ただし `release.keyPassword` の行を消す | 失敗。`release.keyPassword が未設定です` の1行だけ |
| 4 | 確認用の値すべて。ただし `release.storeFile=debug.keystore`(相対) | 失敗。`絶対パスで書いてください` の1行だけ |
| 5 | 確認用の値すべて。ただし `release.storeFile` を存在しない絶対パスに | 失敗。`ファイルが見つかりません` の1行だけ |
| 6 | 確認用の値すべて。ただし `release.storeFile` を `android/gradlew` の絶対パスに | 失敗。`リポジトリの中にあります` の1行だけ |

1 の状態で `./gradlew assembleRelease -q` が成功し、`app-release-unsigned.apk` ができることも確かめる。

- [ ] **Step 5: 通ることを確かめる**

確認用の値すべてで `./gradlew bundleRelease` → 成功。`jarsigner -verify app/build/outputs/bundle/release/app-release.aab` が `jar verified.` を出す。`./gradlew assembleRelease` → `app-release.apk` ができ、`"$ANDROID_HOME/build-tools/36.1.0/apksigner" verify app/build/outputs/apk/release/app-release.apk` が成功する。AAB と APK のバイト数を報告に書く。

- [ ] **Step 6: 値が出ていないことを確かめる**

Step 5 の `bundleRelease` を `--info` 付きでもう一度流し、出力を `W/task-1-bundle-info.log` に保存して、`grep -c -e 'phc_build_check_only' -e 'ca-app-pub-0000000000000000' W/task-1-bundle-info.log` が 0、`grep -c 'storePassword\|keyPassword' …` で一致した行に値(`android`)が続いていないことを確かめる。Step 4 の失敗時の出力にも、確認用の値・鍵のパスが無いこと。

- [ ] **Step 7: 16KB ページの再確認**

Step 5 の `app-release.apk` に対して `"$ANDROID_HOME/build-tools/36.1.0/zipalign" -c -P 16 -v 4 app-release.apk` が終了コード 0 で、検証成功の行を出すこと。`arm64-v8a` と `x86_64` の `.so` の LOAD セグメントの整列が 16384 以上であること(段階1 と同じ方法。`proguard-rules.pro` の 2026-12-10 の記録を参照)。段階3 で課金・広告の SDK を足したあとは確かめていない。結果を `proguard-rules.pro` の確認記録に日付つきで足す。期限: 2027-02-01 以降、対応していない更新は出せない(developer.android.com/guide/practices/page-sizes)。

- [ ] **Step 8: 後始末**

`android/local.properties` を消す。`app/build/outputs/bundle/release/` と `app/build/outputs/apk/release/app-release.apk` を消す(確認用の値で作ったものを残さない)。`ls android/local.properties` が「無い」、`git status --short` が自分の変更と `phone_alert.png` だけであることを確かめる。

- [ ] **Step 9: README を直す**

`local.properties` の項目を7つにする(署名の4項目は「`bundleRelease` に必須。鍵はリポジトリの外に置き、絶対パスで書く」)。「無いリリース版は…ビルド時に警告を1行出します」のあとに「ストア用の `bundleRelease` は、`admob.appId`・`posthog.apiKey`・署名の4項目が揃っていないと止まる」を足す。「## リリース手順」の末尾に「### Android(内部テストまで)」を足し、コマンド1つと成果物の場所、詳しい手順は `docs/android-release-guide.md`(Task 4 で作る)と書く。実装履歴に1〜2行。

- [ ] **Step 10: 確認コマンドを流してコミット・push**

Global Constraints の確認コマンド。`git add android/app/build.gradle.kts android/app/proguard-rules.pro README.md && git commit -m "Android 段階5 Task 1: 署名付き AAB(local.properties の署名4項目)と、ストア用ビルドの検査(鍵・ID が欠けていたら bundleRelease を止める)、16KB ページの再確認" -- <同じパス>`。

---

### Task 2: アプリのアイコン

**Files:**
- Create: `A/scripts/make_icon.swift`
- Create: `RES/mipmap-mdpi/ic_launcher_foreground.png`(108px)、`mipmap-hdpi`(162px)、`mipmap-xhdpi`(216px)、`mipmap-xxhdpi`(324px)、`mipmap-xxxhdpi`(432px)
- Create: `RES/drawable/ic_launcher_background.xml`
- Create: `RES/mipmap-anydpi-v26/ic_launcher.xml`、`RES/mipmap-anydpi-v26/ic_launcher_round.xml`
- Create: `design/android/play-icon-512.png`
- Modify: `A/app/src/main/AndroidManifest.xml`(`<application>` に `android:icon="@mipmap/ic_launcher"` と `android:roundIcon="@mipmap/ic_launcher_round"`)
- Modify: `README.md`(Android の節の lint の既知の指摘を 1 件に、ディレクトリ構成、実装履歴)

**デザインの決定(設計者)。** 元は `IOS/Assets.xcassets/AppIcon.appiconset/AppIcon1024.png`(1024×1024、透明なし、角丸の外は黒)。

- **前景:** 元画像の虫眼鏡(オレンジの輪とその内側)を、中心 (512, 512)・半径 R の円で切り抜く。R は「オレンジの輪の外側の縁がどこも切れない最小の値」(目安 455〜470。元画像を見て決め、決めた値をスクリプトの定数にする)。縁は 2px 幅でなめらかに透明へ。これを 108dp の画布の中央に、**直径 64dp**(安全域 66dp の内側)で置く。円の外は透明。
- **背景:** 左上から右下への線形グラデーション。色は元画像の地の青から採る(始点の色 = 画素 (150, 150)、終点の色 = 画素 (874, 874)。どちらも輪の外・角丸の内側)。スクリプトが2色を `#RRGGBB` で出力し、それを `ic_launcher_background.xml`(108dp の vector、`<gradient android:type="linear">` で (0,0)→(108,108))に書く。
- **Play ストア用(512×512):** 同じグラデーションを全面に敷き、虫眼鏡を直径 448px で中央に置く。角丸も影も付けない(Play 側が付ける)。
- 単色の層(`<monochrome>`)は入れない。

**Interfaces:**
- Produces: `xcrun swift android/scripts/make_icon.swift <元画像> <RES のパス> <design/android のパス> <見本の出力先>`。前景5枚、Play 用1枚、見本3枚(下)を書き出し、背景の2色を標準出力に出す。画像を作り直すときはこのコマンドだけでよい(README に書く)。

- [ ] **Step 1: スクリプトを書く**

CoreGraphics と ImageIO だけを使う(追加の導入なし)。引数が4つでなければ使い方を出して終了コード 2。出力先のフォルダは無ければ作る。

- [ ] **Step 2: 画像と XML を作る**

スクリプトを流し、背景の XML と adaptive icon の XML 2つ(中身は同じ: `<background android:drawable="@drawable/ic_launcher_background"/>`、`<foreground android:drawable="@mipmap/ic_launcher_foreground"/>`)を書く。マニフェストに2属性を足す。

- [ ] **Step 3: lint とビルド**

確認コマンド。lint の結果から `MissingApplicationIcon` が消え、残りは `GradleDependency` 1件。新しい指摘(`IconLauncherShape`、`IconDensities` など)が出たら、内容を報告に書く(直せるものは直す)。

- [ ] **Step 4: 見本で確かめる(Review Focus 4)**

スクリプトは見本を3枚、`W/screens/` に出す: 前景と背景を重ねて、(a) 直径 72dp 相当の円、(b) 72dp の角丸四角(角の半径 12dp 相当)、(c) マスクなしの 108dp 全体。各 432px 基準。3枚とも、輪が切れていないこと、黒い画素が見えないこと((c) でも黒が無いこと)を目で確かめ、報告に書く。

- [ ] **Step 5: エミュレータで確かめる**

API 36 のエミュレータにデバッグ版を入れ(起動は `debugServerUrl` 付き)、ホーム画面のアプリ一覧と、設定アプリの「アプリ情報」のスクリーンショットを `W/screens/icon-launcher-api36.png`・`icon-appinfo-api36.png` に保存する。

- [ ] **Step 6: README を直してコミット・push**

`git add android/scripts/make_icon.swift android/app/src/main/res/mipmap-* android/app/src/main/res/drawable/ic_launcher_background.xml android/app/src/main/AndroidManifest.xml design/android/play-icon-512.png README.md && git commit -m "Android 段階5 Task 2: アプリのアイコン(iOS の画像から作る adaptive icon と Play ストア用 512px、作り直し用のスクリプト)" -- <同じパス>`。

---

### Task 3: Android 8(API 26)での確認と、バックアップからの復元の確認

コードは変えない。確かめて記録するタスク。不具合を見つけたら、直さずに、再現手順と画面を報告する。

**Files:**
- Create: `W/task-3-report.md`(結果の表。Task 4 の手順書が「確認済み・未確認」に写す)
- Create: `W/screens/api26-*.png`、`W/screens/restore-*.png`
- Modify: `README.md`(Android のセットアップに API 26 のイメージと AVD 名、実装履歴に確認の1行)

**Interfaces:**
- Consumes: Task 2 のアイコン。`FS`(偽サーバー)、README の「偽の Amazon 連携」の手順、起動引数 `debugServerUrl`・`debugFakeBilling`・`debugSearchCode`。
- Produces: AVD `sellerlens_api26`。`W/task-3-report.md` の表(項目 / 端末 / 結果 / 画面のファイル名)。

- [ ] **Step 1: システムイメージの取得(依頼者の許可済みのこの1つだけ)**

`sdkmanager "system-images;android-26;google_apis;arm64-v8a"`。**ライセンスへの同意を求められたら、同意せずに止まって報告する。** `avdmanager create avd -n sellerlens_api26 -k "system-images;android-26;google_apis;arm64-v8a" -d pixel`。取得したサイズ(`du -sh`)を報告に書く。

- [ ] **Step 2: Keystore のテスト(8.1・8.6 の未実施分)**

API 26 のエミュレータだけを起動し、`./gradlew connectedDebugAndroidTest`。結果 XML の件数が API 36 のときと同じ 12 件・失敗 0 であること(件数が違えば、どのテストが無いかを書く)。

- [ ] **Step 3: 起動と主な流れ(Review Focus 5)**

偽サーバーを起動し、デバッグ版を API 26 に入れて、次を順に通す。各項目でスクリーンショットを1枚。終わったら `adb logcat -d` に `FATAL EXCEPTION`・`NoSuchMethodError`・`NoClassDefFoundError`・`VerifyError` が無いこと。

1. 起動(告知・無料枠の取得)、4タブの切り替え、アイコン(ホーム画面)。
2. 検索(`debugSearchCode`)→ 結果カード → グラフ → リンクボタン。
3. カメラの画面が開く(エミュレータの仮想カメラ。読み取りの成否は問わない)。
4. 履歴 → 商品詳細。
5. 偽の購入(`debugFakeBilling trial`)→ Pro の表示。
6. 偽の Amazon 連携(README の `curl` の手順)→ 連携済みの表示 → 接続テスト。
7. 仕入れフォーム(手数料・出品制限)→ 保存 → 仕入れタブ → 編集。
8. CSV の共有(共有シートが開くところまで)。
9. 一括出品(偽サーバー)→ 出品済みタブ。
10. アプリを終了して起動し直す → 連携・履歴・仕入れリストが残っている(Keystore の復号が API 26 で通る)。
11. 暗い画面、文字サイズ最大で 2・7 の画面。

- [ ] **Step 4: 縮小した版でも落ちないこと**

`-PminifyDebug` のデバッグ版を API 26 に入れ、Step 3 の 1・2・5・7・10 を通す(R8 の後だけ落ちる箇所の検出)。

- [ ] **Step 5: バックアップと復元 — API 36(`data_extraction_rules.xml`)**

API 36 のエミュレータで、偽サーバーを相手に、検索1回・偽の連携・仕入れ1件・グラフの保存1件を作る。そのあと:

```bash
adb shell bmgr enabled                      # 元の状態を控える
adb shell bmgr list transports              # 「*」の付いた元の transport を控える
adb shell bmgr enable true
adb shell bmgr transport com.android.localtransport/.LocalTransport
adb shell bmgr backupnow jp.sellira.sellerlens     # "Backup finished with result: Success" を確かめる
adb uninstall jp.sellira.sellerlens
adb install <デバッグ版 APK>
adb shell bmgr restore <backupnow が示したトークン> jp.sellira.sellerlens
```

`bmgr` の出力が上と違う(成功と出ない、トークンが出ない)ときは、`adb shell dumpsys backup` の該当部分と一緒に報告する(推測で手順を変えない。公式の手順は developer.android.com/identity/data/testingbackup)。

- [ ] **Step 6: 復元後の確認(Review Focus 6)**

**アプリを起動する前に** `adb shell run-as jp.sellira.sellerlens ls shared_prefs files` を見る。期待: `secure_store.xml` と `device.xml` が無い、`graphs-v2` が無い、履歴(チャンクのフォルダ)と仕入れリスト(`items.json`)と設定の DataStore がある。次に `debugServerUrl` 付きで起動し、期待: 落ちない / 履歴と仕入れリストが見える / 連携は「再連携が必要です」の案内になる(8.1) / Pro ではない / 保存したグラフは無い。端末識別子の値は表示・記録しない(ファイルの有無だけで判断する)。期待と違う点は、そのまま報告に書く。

- [ ] **Step 7: 同じ確認を API 26 で(`full_backup_content.xml`)**

Step 5〜6 を API 26 で繰り返す。API 26 で `bmgr backupnow` が使えないときは、その出力を報告に書き、この項目を「未確認」にする。

- [ ] **Step 8: 後始末**

両方のエミュレータで `bmgr transport` と `bmgr enable` を控えた元の値に戻す。自分が起動したエミュレータと偽サーバーを止め、`pgrep -fl "qemu-system|fake_server.py"` が空、8787 番が空いていることを確かめる。端末間の移行(`<device-transfer>`)はエミュレータでは確かめられないので、報告の「未確認」に書く。

- [ ] **Step 9: README を直してコミット・push**

`git add README.md && git commit -m "Android 段階5 Task 3: Android 8(API 26)での確認とバックアップからの復元の確認(結果の記録、API 26 のエミュレータの手順)" -- README.md`。

---

### Task 4: 依頼者向けの公開手順書、構成図、README の仕上げ

**Files:**
- Create: `docs/android-release-guide.md`
- Modify: `docs/infra.drawio`(Android の箱の注記2か所と、下部の履歴の注記)
- Modify: `docs/BILLING-OPERATIONS.md`(「### デプロイ前に必要な作業」の先頭に、手順書への1行のリンクを足すだけ)
- Modify: `README.md`(「### Android 版の機能」の見出しの「段階4b まで」を「段階5 まで・未公開」に、「## 主要ドキュメント一覧」に手順書、実装履歴)

**Interfaces:**
- Consumes: Task 1 の項目名・コマンド・成果物の場所。Task 2 の `design/android/play-icon-512.png`。Task 3 の `W/task-3-report.md`。設計書 7章・8.1・8.4・8.5・8.6・8.7・8.8・9章・10章。`docs/BILLING-OPERATIONS.md` の「Google Play」の節。`docs/appstore-review-reply/`(iOS の審査メモ。書き方の参考)。

手順書は、Android の開発を知らない依頼者が、上から順に進められる文書にする。1文を短く、操作は番号付き、コマンドは1行ずつのコードブロック。**確かめていないことは「未確認」と書く。** 秘密値は書かない(項目の名前と置き場所だけ)。Play Console・AdMob の画面の文言は、確かめていないものを断定で書かない(「…に当たる項目」と書く)。

- [ ] **Step 1: 事実をコードから拾う**

次を、コードと生成物から確かめて書く(推測で埋めない)。
- 統合後のマニフェストの権限の一覧と、どのライブラリが足したか(`A/app/build/outputs/logs/manifest-merger-release-report.txt`)。
- アプリが外へ送るデータと送り先: 自社サーバー(`P/api/` のヘッダーとクエリ)、PostHog(`P` の `Analytics` の1ファイルを読む。イベント10種とプロパティ)、AdMob、Play Billing、ML Kit。
- 購読のオファーの選び方(`P/billing/OfferSelection.kt`): どのオファーを選び、無ければどうなるか。
- バックアップの対象と除外(`RES/xml/`)。

- [ ] **Step 2: 文言の総点検(設計書 2章「やってはいけないこと」の最後の項)**

`RES/values/strings.xml` と、`P` 配下の画面に出る文字列(コメントを除く)から、iOS 前提の語を探す: `App Store`、`Apple`、`iPhone`、`iPad`、`iOS`、`TestFlight`、`キーチェーン`、`Face ID`、`Touch ID`、`ホームボタン`、iOS の設定アプリの道順(「設定 > プライバシー」の形)。2026-12-11 に設計者が同じ語で検索したときは 0 件だった(コメント行を除く簡易な検索)。あわせて、課金・解約の案内が Google Play の言い方(「Google Play の定期購入」)になっていること、`PaywallCopy` の文面に iOS 固有の語が無いことを読んで確かめる。見つけたら報告に書く。文言だけの直しで済むものはこのタスクで直し(文言を固定している単体テストがあれば合わせる)、動きに関わるものは直さずに報告する。結果(0 件なら 0 件)を `W/task-4-report.md` に書く。

- [ ] **Step 3: 手順書を書く(章立てはこのとおり)**

**0. この文書について** — いまの状態(アプリは段階5 まで実装済み・未公開、サーバーの Google 検証は未デプロイ)。確認済みのこと(単体テスト、エミュレータ+偽サーバー、Task 3 の結果)と、未確認のこと(実機・本番・本物の購入・本物の Amazon)。

**1. 全体の順序** — 表で、順番 / すること / だれが / 待ち時間 / 前提。順番はこのとおり:

1. Play Console のアカウントの種別を確かめる。2023-11-13 より後に作った個人アカウントは、本番の申請の前に「12人以上が14日連続で参加したクローズドテスト」が要る(申請の審査は通常7日以内)。当てはまるなら、5 の直後にクローズドテストを始めて待ち時間を並行で消化する(設計書 4.2 の指摘)。
2. アップロード鍵を作る(2章)。
3. AdMob に Android アプリを「未公開」で足し、アプリ ID と広告ユニット5つ(`search_ad`・`products_bottom`・`purchase_bottom`・`settings_bottom`・`rewarded_scan`)を作る。リワードに SSV の URL を設定する。
4. `android/local.properties` を書いて `bundleRelease`(2章)。
5. Play Console でアプリを作り(Play アプリ署名は Google が作る鍵)、AAB を内部テストへ上げる。**定期購入の商品は、課金ライブラリ入りのビルドをどれかのトラックへ上げたあとでないと作れない。** 初回はテスト用のリンクが有効になるまで数時間かかることがある。
6. 定期購入を作る: 商品 ID `jp.sellira.sellerlens.pro.monthly`、月額・自動更新、利用者に見える価格が ¥1,980、7日間無料の特典(対象は新規の購読者)。Step 1 で確かめたオファーの選び方を書く。販売には Google のお支払いプロファイルの設定が要る。
7. ライセンステスターを登録する(登録しないテスターは、テスト版でも実際に課金される)。
8. Google Cloud のサービスアカウントと権限、Secrets 2つ(`docs/BILLING-OPERATIONS.md` を参照)。
9. サーバーをステージング → 本番へデプロイする。KV の `config-android` を作る(画像の URL は https)。**デプロイより先にアプリを公開しない**(購入が承認されず3日で返金される。8.4)。
10. 実機で確認する(3章)。
11. Play Console の「アプリのコンテンツ」(4章・5章・6章)と掲載情報。
12. (個人アカウントのとき)クローズドテスト → 本番の申請。
13. 公開後: AdMob のアプリをストアの掲載にリンクする、`app-ads.txt`(`sellira-site`)を確かめる、Keepa のトークン残量を見る。

**2. ビルドの準備** — アップロード鍵を作るコマンド(`keytool -genkeypair -v -keystore <リポジトリの外の絶対パス> -alias upload -keyalg RSA -keysize 2048 -validity 10000`)。鍵とパスワードの保管とバックアップ(失くしても Play Console から再設定を申請できるが、数日かかる)。`local.properties` の7項目(名前と意味。値の例は書かない)。`./gradlew bundleRelease` と成果物の場所。止まったときの文言の読み方。`versionCode` は上げるたびに `A/app/build.gradle.kts` を1つ増やす。

**3. 実機で確認すること** — 表(番号 / 手順 / 期待する結果 / 結果を書く欄)。設計書 7章の依頼者担当分と、8.4・8.5・8.6・8.8 の「段階5の実機確認」の項目を**すべて**、次の区分で並べる。1項目に1つの確認。
- 検索とスキャン(実カメラの精度と速度、OCR、**縮小した版での実検索1回**、無料枠とクールダウン)
- 課金(購入直後に再起動なしで Pro、無料体験、復元、解約後の失効、15分後の更新、支払い失敗後の猶予、購入シートの表示中に Play ストアが落ちたとき、ペイウォールの価格表示)
- 広告(Pro で1つも出ない・再インストール直後を含む、バナーとタブ・ボタンの間隔、キーボードの開閉、リワードの付与・途中で閉じたとき、横長の自社広告。**本番の広告を自分で押さない**)
- Amazon 連携(本物の認可画面の往復、アプリへ自動で戻るか、戻りが2回届かないか、既定のブラウザが Chrome 以外、2段階認証で別のアプリへ行って戻る、認可を取り消したあとの見え方。**連携はリリース版で行う**)
- 出品(1件の出品、60秒の待ち、結果が分からなかったときの「出品結果未確認」、同じ SKU での出し直し)
- 保存と復元(端末の移行・OS の更新のあとの連携と Keepa キー、アンインストールで連携が消えること)
- 表示と操作(TalkBack、日本語の変換入力、送料の追加ダイアログとキーボード、3ボタン操作、切り欠き、暗い画面、文字サイズ最大、利益アラートの振動、CSV を表計算アプリで開いたときの文字化け、Login with Amazon ボタンのぼやけ)
- Android 8 の実機(あれば)

**4. データ セーフティの申告の材料** — 表(データ / 送り先 / 目的 / 利用者が止められるか / 根拠)。Step 1 で確かめた事実だけを書く。SDK の分は公式の開示ページの URL を根拠にする(AdMob: developers.google.com/admob/android/privacy/play-data-disclosure、ML Kit: developers.google.com/ml-kit/android-data-disclosure)。未確認として残すもの: ML Kit のテキスト認識の個別の記載、Play Billing の開示、Auto Backup が「収集」に当たるか。権限の一覧と由来。広告 ID の権限(`AD_ID`)が入っていること。**申告の回答そのものは依頼者が Play Console の質問を見て決める**と書く。

**5. プライバシーポリシーに足す文面の下書き** — `docs/BILLING-OPERATIONS.md` の「プライバシー説明の更新」の Apple 向けの文面を、Google Play 向けに直したもの(購入トークン、匿名のセッション、Android Keystore、90日の保持)。AdMob・PostHog・ML Kit の記載が今のポリシーにあるかは、別リポジトリ(`sellira-site`)なので未確認と書く。

**6. 審査員向けの説明(アプリへのアクセス)の下書き** — 英語。無料の機能はログイン不要。Pro の機能は定期購入(7日間無料)の先にある。出品と一部の表示は Amazon のセラーアカウントとの連携が要る(第三者のログイン)。**審査用に Amazon のアカウントを渡すかどうかは依頼者が決める**(iOS の審査でどうしたかを `docs/appstore-review-reply/` から拾って併記する)。

**7. 依頼者が決めること** — それぞれ、選択肢と、決めないとどうなるか。
- Keepa の共有トークン(補充は毎分5。Android の無料利用者が増えると先に詰まる。プランの引き上げか、Android の無料枠の調整か)。
- SP-API のアプリ掲載に Android 版の追加申請が要るか(未確認)。
- iOS と同じ既知の弱点(8.7 の5つ)を直すか(直すなら iOS と同時)。
- 「出品結果未確認」の印(8.8。iOS に無い動き)を iOS にも入れるか。
- 実機の確認のあとで決めるもの(8.4: ペイウォールの商品情報の取り直し、自社広告の https 限定、サーバーの Google 検証の上限値)。
- 期限のある更新: `targetSdk` 37(期限日は未発表。2027 年春に確認)、Play Billing(9 系の期限は 2028-08-31)、16KB ページ(2027-02-01。対応済み)。

**8. やめるとき** — `docs/BILLING-OPERATIONS.md` の撤退手順への参照(購読者がいる間は Secrets を消せない)。

- [ ] **Step 4: 構成図を直す**

`docs/infra.drawio` の Android の箱の注記を「段階5 まで実装済み・未公開」に、下部の履歴の注記に「2026-12-11 段階5: 署名付き AAB・アイコン・手順書。サーバーの Google 検証は未デプロイのまま」を足す。箱・線・配置は変えない(4b と同じく、サーバー・外部サービスは増えていない)。XML として読めること(`xmllint --noout docs/infra.drawio`)。別のセッションの変更が混ざっていないこと(`git diff -- docs/infra.drawio` が自分の変更だけ)。

- [ ] **Step 5: 手順書を読み直す**

設計書 8.4・8.5・8.6・8.8 の「段階5」の項目を1つずつ手順書の3章・7章と突き合わせ、載っていない項目が無いことを確かめる(突き合わせの表を `W/task-4-report.md` に書く)。秘密値・本番の ID・端末識別子が書かれていないこと。「確認済み」と書いた項目に、だれがどの環境で確かめたかが付いていること。

- [ ] **Step 6: 確認コマンドを流してコミット・push**

`git add docs/android-release-guide.md docs/infra.drawio docs/BILLING-OPERATIONS.md README.md && git commit -m "Android 段階5 Task 4: 依頼者向けの公開手順書(順序、ビルドの準備、実機確認、データ セーフティの材料、決めること)、構成図と README の更新" -- <同じパス>`。

---

## 完了の定義(設計書 7章)

- `./gradlew testDebugUnitTest assembleDebug assembleRelease lint` が成功(1000 件・失敗 0、lint は `GradleDependency` 1件)。
- 鍵と ID を書けば `./gradlew bundleRelease` の1コマンドで署名付き AAB ができ、欠けていれば止まる。
- アプリのアイコンがある。
- Android 8 と復元の確認の結果が記録されている(未確認は未確認と書いてある)。
- 依頼者向けの手順書がある。
- 依頼者の実機確認が済むまで「動作確認済み」とは言わない。
