# セラーレンズ Android版 設計書

- 作成日: 2026-12-09
- 状態: 承認待ち
- 凡例: 【依頼者決定】= 依頼者が会話で決めたこと。【設計者判断】= 設計者(Claude)が決めたこと。依頼者は覆せる。

## 1. 目的と理由

App Store で公開中の iPhone アプリ「セラーレンズ」と同じことができる Android アプリを作り、Google Play で公開する。

- 理由【依頼者決定】: お客さんを Android ユーザーからも集めたい。
- 成功の定義【依頼者決定】: 最初の公開の時点で、今のセラーレンズのすべての機能が Android で使える。

## 2. ゴール / 非ゴール / やってはいけないこと

### ゴール

1. README「主な機能」「料金体系」に書かれた iOS 版の全機能が、Android で同じ条件(無料 / Pro / 要連携)で動く。
2. Pro(月額 ¥1,980、初回7日間無料体験)を Google Play の定期購入で販売し、サーバーで購入を検証する。
3. 署名付きの AAB(Google Play 提出形式)をコマンド1つで作れる。
4. iOS 版と既存サーバーの動作を一切変えない。

### 非ゴール(今回は作らない)

- iOS と Android をまたぐ購読の共有(iPhone で買った Pro を Android で使う)。匿名設計を捨ててログインを導入する必要があるため。
- iOS とのコード共有(Kotlin Multiplatform 等)。
- タブレット・折りたたみ端末向けの専用レイアウト。横向き表示。
- Google からの購読通知(RTDN / Pub/Sub)の受信。理由は 6.1 に記載。
- Google Play のストア掲載文・スクリーンショット・データセーフティ申告の作成。アプリ完成後の別作業とする。
- iOS 版の端末内データ(履歴・仕入れリスト)の Android への移行。
- 日本以外への配信、EEA 向けの同意管理(UMP)。iOS 版も導入していない。

### やってはいけないこと(動いても失敗とみなす)

- 既存 iOS 利用者の課金・Pro 判定・Amazon 連携・無料枠を壊す、または挙動を変える。
- Amazon の refresh token を、他のアプリが読める形で端末上に流す。
- Amazon 由来のデータ(ASIN、価格、出品者 ID など)を PostHog へ送る(`ios/.../Store/Analytics.swift` 冒頭の制約と同じ)。
- 秘密値(署名鍵、サービスアカウント鍵、管理トークン)をリポジトリにコミットする。
- 画面に「App Store」「Apple ID」「iPhone」など iOS 前提の文言を残す。

## 3. 制約

- 開発は実質1人 + Claude。実装はサブエージェント(sonnet)へ委譲し、メインは設計とレビューを行う(`CLAUDE.md`)。
- 作業用 Mac に JDK・Android SDK・adb が無い(2026-12-09 確認)。Homebrew と空きディスクはある。
- Google Play 開発者アカウントの有無・種別は未確認。個人アカウント(2023-11-13 以降作成)の場合、本番公開の前に12人以上×14日連続のクローズドテストが必要。
- Google Play の新規アプリは対象 API レベル 36 以上が必要(2026-08-31 以降。着手時に公式ページで再確認する)。
- サーバーの本番デプロイは手動(`npx wrangler deploy`)。デプロイは依頼者の確認を得てから行う。
- 実機カメラ・実購入・実広告・Amazon 連携の実動作は、実機と各管理画面が無いと確認できない。

## 4. 検討した進め方

### 4.1 アプリの作り方

| 案 | 内容 | 利点 | 欠点 |
|---|---|---|---|
| A. Kotlin + Jetpack Compose(採用) | Android ネイティブで `android/` に新規作成 | カメラの近距離ピント・連続スキャン・課金・広告を公式 SDK で直接扱える。iOS に触れない | iOS と二重実装。機能追加のたびに2回作業 |
| B. Flutter | Android 版だけ Flutter で作る | 将来 iOS も統合できる余地 | iOS の既存コードは使えず二重実装は同じ。カメラ・課金・広告がプラグイン越しになる |
| C. Kotlin / Compose Multiplatform | 共通層を作り iOS も将来置き換える | 計算ロジックの食い違いを防げる | 公開中の iOS 版 約14,500行を書き換える危険。「iOS に触れない」と両立しない |

5人の独立レビューで A に異論は出なかった。【設計者判断】A を採用。

### 4.2 公開の範囲と順序

| 案 | 内容 |
|---|---|
| A(採用) | 全機能が揃ってから初めて Google Play へ上げる |
| B | 本番公開は全機能のまま、途中段階からテスト配布へ上げて待ち時間を並行で消化する |
| C | 無料機能だけで先に本番公開し、課金・出品は後から足す |

【依頼者決定】A。

設計者の指摘(残す): 個人アカウントの場合、完成後に14日以上のテスト期間が丸ごと乗る。アカウント種別が分かった時点で、テスト配布だけ前倒し(B)に切り替えられるよう、作る順序は「各段階の終わりでビルドが通り動く」形にする(8章)。

### 4.3 課金の検証

| 案 | 内容 | 欠点 |
|---|---|---|
| A(採用) | 既存の BillingDO と署名付き利用資格に Google Play の検証を足す | `state.js` と保存キーが Apple 前提のため一般化が必要 |
| B | RevenueCat を採用 | iOS は自前検証のまま残り二重管理。外部依存と費用が増える |

【設計者判断】A。

## 5. Android アプリの設計

### 5.1 基本方針

- **iOS 版のソースが仕様書である。** 画面構成・文言・計算・状態遷移は `ios/BarcodeSedori/Sources/` を読んで同じ挙動にする。この設計書は「Android で変わる点」と「決めておくべき境界」だけを書く。iOS 版に書かれていない挙動を新しく発明しない。
- 置き場所: リポジトリ直下の `android/`。Gradle Wrapper を含める。
- アプリ ID(パッケージ名): `jp.sellira.sellerlens`(iOS の Bundle ID と同じ)。表示名「セラーレンズ」。
- 対応 OS: minSdk 26(Android 8.0)、compileSdk 37.1 / targetSdk 36(2026-12-09 変更: 最新安定版の Compose BOM が compileSdk 37.1 以上を要求するため。実行時の挙動を決める targetSdk は 36 のまま)。【設計者判断】端末識別子の仕様(5.5)が Android 8.0 から安定するため。
- 縦向き固定。スマートフォン向けレイアウトのみ。
- バージョンは 1.0.0 (versionCode 1) から始める。iOS とは独立に採番する。

### 5.2 構成

- 単一モジュール `android/app`。パッケージは iOS のフォルダと同じ分け方にする: `api` / `ads` / `models` / `scanner` / `store` / `ui`。iOS の1ファイルに Kotlin の1ファイルが対応する形を基本とし、対応が追えるようにする(今後の機能同期のため)。
- 画面: Jetpack Compose + Material 3。ブランド色は iOS と同じ `#4169E1`。下部タブは iOS と同じ4つ(検索 / 履歴 / 仕入れ / 設定)。
- 状態管理: `ViewModel` + `StateFlow`。iOS の `.shared` シングルトンは、アプリ起動時に1回作る手動のコンテナ(`AppContainer`)で置き換える。DI フレームワーク(Hilt 等)は入れない。
- 通信: OkHttp + kotlinx.serialization。Retrofit は入れない(エンドポイントは十数個)。
- 戻る操作: システムの戻る(ボタン / ジェスチャー)で、ダイアログ・シート・複数選択モード・商品詳細が1段ずつ閉じること。

### 5.3 iOS の仕組みと Android での対応

| iOS | Android |
|---|---|
| AVFoundation + Vision(バーコード / OCR) | CameraX + ML Kit(barcode-scanning、text-recognition。モデルは同梱版を使い、初回ダウンロード待ちを作らない) |
| Swift Charts(価格・ランキング・出品者数グラフ、履歴のミニグラフ) | Compose の Canvas で自前描画。グラフ用ライブラリは入れない【設計者判断】 |
| StoreKit 2 | Play Billing Library(着手時点の最新安定版。廃止期限を公式 FAQ で確認) |
| GoogleMobileAds(バナー / リワード) | Google Mobile Ads SDK(Android)。バナーはアダプティブ |
| PostHog iOS | PostHog Android。詳細は 5.9 |
| Keychain(秘密値) | Android Keystore の鍵で AES-GCM 暗号化して保存する小さな `SecureStore`。Auto Backup の対象から除外。復号に失敗したら「未設定」として扱う |
| UserDefaults(設定) | DataStore (Preferences) |
| 履歴の分割ファイル / グラフ保存 / 仕入れリスト | iOS と同じファイル分割方式を移植する(Room は入れない)。上限値も同じ(履歴5,000件、グラフ5,000ファイル) |
| SFSafariViewController(リンクボタン) | Custom Tabs |
| ASWebAuthenticationSession(Amazon 連携) | Custom Tabs + 6.3 の暗号化した戻り |
| ATT(トラッキング許可) | 無し。対応する画面・処理は作らない |
| SKStoreReviewController | Play In-App Review API。表示条件(`REVIEW-PROMPT.md`)は同じ。「ATT 表示から5分」の条件だけ除く |
| 振動(スキャン成功 / 利益アラート) | `Vibrator` / `HapticFeedback`。設定項目は iOS と同じ2つ |
| CSV の共有シート | `FileProvider` + 共有インテント(UTF-8 BOM 付きは同じ) |

商品画像の読み込みには Coil を使う。上の表と Coil、Navigation Compose、In-App Review 以外の依存を足すときは、実装せずに設計者へ報告する。

### 5.4 スキャナー

- 読み取り対象は EAN-13 のみ(iOS と同じ)。コード判定・ISBN-10 → 13 変換・連続読み取りの抑止は iOS の実装に合わせる。
- 近距離ピント: 背面カメラ、連続オートフォーカス、タップでピント合わせ。iOS の機種別調整に当たるものは、実機で確かめるまで決められない。まず標準設定で作り、実機確認の結果で調整する(作り手に任せる範囲)。
- カメラ許可を拒否したときの案内画面は iOS と同じ内容にし、遷移先を Android の設定画面にする。

### 5.5 端末識別子(無料枠の単位)

- `Settings.Secure.ANDROID_ID` から導出した UUID 形式の文字列を `X-Device-Id` とリワード広告の `custom_data` の両方に使う(この2つは必ず同じ値)。
- Android 8.0 以降の ANDROID_ID は「署名鍵 × ユーザー × 端末」ごとの値で、再インストールしても変わらない(公式仕様。実機確認は未実施)。初期化では変わる。
- ANDROID_ID が取れない端末だけ、乱数 UUID を生成して保存する。
- Play Integrity などの端末証明は入れない【設計者判断】。悪用の実害を計測しておらず、iOS 側にも無いため。
- ANDROID_ID は署名鍵ごとに別の値になるため、デバッグ版・アップロード鍵で署名した版・Play 署名の版は、同じ端末でも別の端末として数えられる。これは許容する【設計者判断】。1つのビルドの中では `X-Device-Id` と `custom_data` が必ず一致するので、リワードの付与先が食い違うことはない。
- 無料枠・クールダウンの値は iOS と同じにする【設計者判断】。サーバーの無料枠設定にプラットフォーム別の分岐は足さない。Keepa の逼迫(10章)への対処で Android だけ値を変える必要が出たら、それは別の設計変更として扱う。

### 5.6 課金(アプリ側)

- 商品 ID: `jp.sellira.sellerlens.pro.monthly`(iOS と同じ文字列。Play Console で定期購入として作る)。基本プランは月額自動更新、特典として7日間の無料体験。
- 価格・無料体験の期間はアプリに埋め込まず、Play Billing の商品情報から読む。
- 購入開始時、サーバーの匿名セッション ID(sid)を `obfuscatedAccountId` に入れる。
- 購入・復元・起動・前面復帰のたびに `purchaseToken` をサーバーへ送り、利用資格を受け取る。Pro 判定はサーバーが発行した資格だけを見る(iOS の `BillingClient` / `EntitlementStore` と同じ状態遷移)。
- 承認(acknowledge)はサーバーが検証時に行う。アプリは行わない(3日以内に承認しないと自動返金されるため、検証と承認を1か所にまとめる)。
- 課金画面(ペイウォール)の文言は Google Play 向けに書き直す。請求額・請求周期・無料体験の条件・「Google Play の定期購入から解約できる」旨を表示する。

### 5.7 広告

- 枠は iOS と同じ5つ(`search_ad` / `products_bottom` / `purchase_bottom` / `settings_bottom` / `rewarded_scan`)。
- 広告ユニット ID は `GET /api/ads?platform=android` で取得する(6.2)。iOS 用の ID を Android で使わない(AdMob のポリシー違反)。
- AdMob のアプリ ID(Android 用)は `AndroidManifest.xml` に書く。依頼者が AdMob で Android アプリを登録するまでは、Google 公式のテスト用 ID を使う。
- リワード広告は SSV(`/api/admob/ssv`)で付与する。サーバーのコードは変えない。
- Pro は全枠で広告を出さない。

### 5.8 開発者向け機能

- デバッグビルドだけに、サーバー URL の切り替え、Pro 強制、無料枠リセットを入れる(iOS の `#if DEBUG` と同じ範囲)。リリースビルドには含めない。
- 無料枠リセット用の管理トークンは `android/local.properties`(git 管理外)から読む。ソースに書かない。

### 5.9 行動計測(PostHog)

iOS の `Store/Analytics.swift` と同じ方針を Android でも構造で守る。

- 送信先: iOS と同じ PostHog プロジェクト(同じ API キー、同じホスト `https://us.i.posthog.com`)。API キーが空のビルドでは初期化も送信もしない。
- 送れるもの: iOS と同じ10種類のイベントを、同じ名前・同じプロパティで送る。
  `app_launched` / `search_succeeded`(source) / `search_failed`(reason) / `purchase_list_added` / `bulk_listing_succeeded`(count) / `paywall_shown`(trigger) / `pro_purchased` / `amazon_link_completed` / `rewarded_ad_watched` / `quota_exhausted`。
  プロパティの値は iOS と同じ列挙値に限る。Android だけのイベントや値を足すときは、実装せずに報告する。
- 送れない作りにする: 呼び出し側に公開するのは閉じた型(Kotlin の `sealed` クラスと `enum`)を受け取る `capture` だけにする。任意の文字列や Map を受け取る口は公開しない。PostHog の SDK を import するのは `Analytics` の1ファイルだけにする。
- 設定値(iOS と同じ):
  - セッションリプレイは無効。画面に Amazon 由来のデータが映り込むため。
  - 画面遷移の自動収集は無効。
  - アプリのライフサイクルイベントの自動収集は有効。
  - `distinct_id` は設定しない。PostHog が自動生成する匿名 ID に任せ、`identify` も呼ばない。無料枠用の端末識別子(5.5)と分析データを突き合わせられないようにするため。
- iOS と Android の見分け方: SDK が自動で付ける OS のプロパティ(`$os` など)で見分ける。独自の `platform` プロパティは足さない【設計者判断】。
  未確認事項: PostHog Android が OS 名を自動で付けることは、公式ドキュメントでまだ確認していない。段階3の着手時に確認し、付かない場合に限り、全イベントに固定値 `platform: "android"` を付ける(固定値なので Amazon 由来のデータは入らない)。その場合は iOS 側にも同じプロパティが要るかを依頼者に確認する。
- 上記以外で SDK が既定で自動収集するもの(ディープリンク、アプリのインストール情報など)は、Amazon 連携の戻り URL(6.3)が記録されないことを確認する。記録されうる設定は無効にする。

## 6. サーバーの変更(すべて追加のみ)

共通の原則: 既存の iOS 向け経路・応答・保存データの形は変えない。変更のたびに既存テスト(`cd server && npm test`)を全件通す。新しい npm 依存は入れない。

### 6.1 Google Play の購入検証

- `POST /api/billing/session`: 本文に `platform: "android"` があるときは、Apple の鍵ではなく Google の設定の有無を確認する。応答の形は同じ(`appAccountToken` に sid が入る。Android はこれを `obfuscatedAccountId` に使う)。
- `POST /api/billing/google/verify`(新設): 本文 `{ purchaseToken }`。Play Developer API(`purchases.subscriptionsv2.get`)で照会し、パッケージ名・商品 ID・購読状態・有効期限を確認する。未承認なら承認する。応答の形は既存の `/api/billing/verify` と同じ。
- `POST /api/billing/refresh`: 既存の経路を使う。資格に入れた識別情報から Apple / Google を見分ける。
- 境界(後から変えにくいので先に決める):
  - 購読の保存先(DO 名)は `subscription:google:<purchaseToken の SHA-256>` とし、Apple の `subscription:<environment>:<originalTransactionId>` と衝突しない。
  - 署名付き資格に `provider` を足す。**`provider` が無い資格は Apple として扱う**(発行済みの iOS 向け資格は最長90日有効なため)。
  - `environment` は既存の2値を使う。Google のテスト購入(ライセンステスター)は `Sandbox`、それ以外は `Production`。
  - `purchaseToken` は DO に保存し、資格にはハッシュだけを入れる。
  - 状態の評価は Google 用の関数を新設する。有効: ACTIVE / IN_GRACE_PERIOD / CANCELED(期限まで)。無効: ON_HOLD / PAUSED / EXPIRED / PENDING。Apple 用の `evaluate` は変更しない。
- 認証: サービスアカウントの秘密鍵で JWT を署名し、Google のトークンエンドポイントでアクセストークンを得る。Workers の標準 API だけで実装する。
- 再照会の間隔は既存と同じ(通常15分、強制時5秒)。Google 障害時の扱いも既存の Apple 障害時と同じ(検証済みの状態を最長24時間再利用)。
- **購読通知(RTDN)は入れない**【設計者判断】。アプリ使用中は最長15分ごとにサーバーが Google へ照会するので、返金・解約は「次にアプリを使ってから15分以内」に反映される。通知が必要になるのは、使用中の即時失効が要るときだけ。後から足しても既存の設計と矛盾しない。
- 新しい Secrets(名前のみ): `GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL`、`GOOGLE_PLAY_SERVICE_ACCOUNT_KEY`。
- 撤退手順: Android 版をやめるときは、購読者がいなくなってから Google 用の経路と Secrets を削除する。購読者がいる間は止められない(これが最大の撤退コスト)。

### 6.2 広告設定のプラットフォーム分け

- `GET /api/ads?platform=android` は KV の `config-android` キーを返す。キーが無ければ全枠 null(広告なし)を返す。iOS 用の `config` へはフォールバックしない。
- `platform` が無いリクエストは今までどおり `config` を返す。

### 6.3 Amazon 連携の戻り(トークンの横取り対策)

現状、連携完了後に `barcodesedori://spapi-auth?refresh_token=...` でアプリへ戻している。iOS は認証セッションが戻りを直接受け取るので安全だが、Android では同じスキームを別のアプリが登録すると refresh token を受け取れてしまう。

【設計者判断】Android では、戻りに載せるデータをアプリの公開鍵で暗号化する。

1. アプリが連携のたびに使い捨ての鍵ペア(P-256)を作り、公開鍵を付けて `/oauth/login?platform=android&pk=...` を Custom Tabs で開く。
2. サーバーは署名付き state に `platform` と公開鍵を含める(state は自己完結・サーバー無保存のまま)。
3. コールバックで、サーバーは使い捨て鍵との ECDH + HKDF + AES-GCM で `refresh_token` と `selling_partner_id` を暗号化し、`barcodesedori://spapi-auth?v=2&epk=...&ct=...` で戻す。
4. アプリは手元の秘密鍵で復号し、`SecureStore` に保存する。秘密鍵は連携の完了・失敗・キャンセルのいずれでも破棄する。

- Amazon 側の設定は変えない。SP-API アプリ、LWA のクライアント、リダイレクト先(`LWA_REDIRECT_URI` = `https://api.sellira.jp/oauth/callback`)は iOS と共通で、Amazon から見える相手はサーバーだけである。Android 用に別のアプリ登録や別のリダイレクト先は作らない。(Amazon の掲載審査上の届け出が要るかは技術とは別の未確認事項で、9章8に残す。実装は止めない。)
- 横取りしたアプリが得るのは暗号文だけになる。refresh token をサーバーに保存しない方針も変わらない。
- `platform` が無い state(iOS)は今までどおり平文で戻す。既存の state 形式も引き続き検証できること。
- 見送った代替: HTTPS の App Links。検証に Play の署名鍵の指紋が要り公開前に試しにくいこと、ブラウザや端末設定によってはアプリが開かずトークン入り URL がブラウザに残ることが理由。(2026-12-09 の5人レビュー時点では App Links を推していたが、この2点を確認して変更した。)
- 暗号の部品は標準の組み合わせに限る(独自の暗号方式を作らない)。サーバーと Android の両方で、既知の入力に対する単体テストを書く。

### 6.4 変えないもの

検索、グラフ、無料枠、IP レート制限、告知、手数料見積り、出品制限、出品、AdMob SSV は Android からそのまま使える。変更しない。

### 6.5 サーバー実装のレビューで決まった、アプリ側の契約(2026-12-09 追記)

- `/api/billing/refresh` が 400 `purchase_not_found` を返したら、Pro ではない扱いにし、Play Billing から購入を取り直して `/api/billing/google/verify` を呼ぶ(購読終了から90日後に保存が消えた場合や、Google が購入を無効と返した場合に起きる。Apple は同じ場面で `pro:false` を返す)。
- `/api/billing/google/verify` と `/api/billing/refresh` の 429 は待って再試行する。購入直後に 429 や 503 が続いても、同じ purchaseToken で検証をやり直す(承認はサーバーが行い、3日以内に成功しなければ Google が自動で返金する)。
- `GET /api/ads?platform=android` の `slots` は、キーが無い枠も `null` の枠も非表示として扱う(`config-android` が無い間は `slots: {}` が返る)。
- Amazon 連携の戻りは `v=2` で、自分が始めた流れの鍵で復号できたものだけを受け付ける。`refresh_token=` を含む平文の戻り(iOS 用の形式)は Android では拒否する(受け付けると、別のアプリが他人のトークンを差し込める)。
- 実機・実環境で確かめること: 支払い失敗後の猶予期間中も Pro が付くか、4要素の `state`(約250文字)が Amazon を往復するか。

## 7. 検証の方法

| 対象 | 方法 | 誰が |
|---|---|---|
| 計算・判定(利益アラート、SKU 採番、手数料概算、出品価格の自動入力、CSV、ISBN 変換、履歴の分割保存、グラフ保存、レビュー依頼条件、課金クライアントの状態遷移、API エラーの変換、連携の復号) | JVM の単体テスト。iOS の `ios/tests/` 8本に対応するテストを必ず移植する | Claude |
| サーバーの追加分 | `node --test`。Google の応答はモック。既存439件の成功を維持 | Claude |
| ビルド | `./gradlew assembleDebug testDebugUnitTest lint` が成功 | Claude |
| 画面の表示と遷移 | エミュレータで起動し、主要画面のスクリーンショットを確認 | Claude |
| 実カメラでのスキャン・OCR の精度と速度 | 実機 | 依頼者 |
| 実購入・無料体験・復元・解約後の失効 | Play Console のライセンステスター + 実機、ステージング Worker | 依頼者(手順は Claude が用意) |
| 実広告・リワード付与 | テスト広告で確認後、実機 | 依頼者 |
| Amazon 連携の往復 | 実機 | 依頼者 |

完了の定義: 上の Claude 担当分がすべて成功し、依頼者担当分の確認手順書があり、署名付き AAB が作れること。依頼者担当分の実機確認が済むまでは「動作確認済み」とは言わない。

## 8. 作る順序

全体を1つの設計とし、実装計画は段階ごとに分けて書く。各段階の終わりで、ビルドが通り、その段階の機能がエミュレータで動くこと。

| 段階 | 内容 |
|---|---|
| 0. 環境と土台 | Homebrew で JDK 17 と Android SDK(コマンドラインツール、エミュレータ、API 36 のシステムイメージ)をこの Mac に導入する(合計およそ8〜12GB。Android Studio は入れない)。`android/` の雛形、4タブの枠、テーマ、設定の保存、API クライアント、端末識別子 |
| 1. 検索の中核 | バーコードスキャン、手入力検索、結果カード、無料枠とクールダウン、グラフ、リンクボタン、履歴とグラフ保存、告知ポップアップ、OCR |
| 2. サーバー | 6.1 / 6.2 / 6.3。段階1と並行して進められる(触るファイルが重ならない)。完了条件は、Google の応答をモックした単体テストの成功と既存テスト全件の成功まで。実際の Google との接続確認は、依頼者がサービスアカウントとライセンステスターを用意したあと、ステージング Worker へのデプロイ(依頼者の確認後)で行う |
| 3. 収益 | Play Billing と課金画面、利用資格、バナーとリワード広告、PostHog、レビュー依頼 |
| 4. Pro 機能 | 利益アラート、仕入れリストと仕入れフォーム、SKU、送料プリセット、説明文テンプレート、CSV、Amazon 連携、オファー一覧、手数料、出品制限、単品出品と一括出品 |
| 5. 仕上げ | 文言の総点検、アイコン、リリース署名と AAB、README と `docs/infra.drawio` の更新、依頼者向けの確認手順書 |

### 8.1 段階0のレビューで決まった、後の段階の計画に入れる事項(2026-12-09 追記)

段階0(土台)の全体レビューで、今は直さず後の段階で扱うと決めたもの。各段階の計画を書くときに必ず取り込む。

**段階1(検索・スキャン・履歴)**
- 完了条件に「R8 で縮小したリリースビルドで JSON の読み取りが動くこと」を入れる。リリース APK をデバッグ鍵で署名したコピーをエミュレータに入れ、起動時の告知・無料枠の取得と、実際の検索1回(無料枠1回分と Keepa のトークンを使う)で結果カードが出ることを確かめる。`mapping.txt` に `SearchResult$$serializer` と `CodeTypeSerializer` が残っていることも確かめ、結果を `proguard-rules.pro` のコメントに残す。keep ルールは失敗が出たときだけ足す。
- 縦向き固定は、画面の短辺が 600dp 以上の端末(タブレット、折りたたみの内側画面)では効かない(Android 16 は targetSdk 36 のアプリの向き・サイズ変更の制限を無視する)。スキャナーのプレビューと結果カードは、横向きや幅の変化でも壊れないように作る。回避用のマニフェスト設定 `android.window.PROPERTY_COMPAT_ALLOW_RESTRICTED_RESIZABILITY` は targetSdk 37 では使えないので、恒久策にしない。
- 通信エラーの文言を画面側で日本語にする。`ApiError.Underlying` は元の例外の英語メッセージ、`ApiError.Http` は応答本文をそのまま含む(Cloudflare の 52x では HTML になる)。原因の型(`UnknownHostException`、`SocketTimeoutException` など)から iOS と同等の日本語へ対応させる。

**段階3(課金)**
- 本物の `BillingAuthorizer` は `/api/billing/session` を呼ぶため、`ApiClient` と互いに依存する。遅延生成にするか、課金専用のクライアントを分けるかを計画で決める。

**段階4(Amazon 連携・出品・Keepa キー)**
- Keystore の鍵が恒久的に使えなくなった端末(`KeyPermanentlyInvalidatedException` など)では、秘密値の保存が毎回失敗し、今の作りでは利用者に知らされない(連携直後は使えるが、再起動で未連携に戻る)。暗号化が鍵の不良で失敗したら、鍵の別名 `sellerlens.secure.v1` と `secure_store` を消して作り直し、1回だけ再試行する。保存の失敗を画面へ伝える経路も作る。
- 秘密値の入力欄では、前後の空白を除き、ヘッダーに使えない文字(改行、非 ASCII)を含む値を保存前に弾く(送信側は、使えない値のヘッダーを付けずに送る安全側の動作になっている)。
- バックアップからの復元で「連携オンの設定だけが戻り、トークンが無い」状態になる。iOS の `needsSpApiRelink` に当たる再連携の案内を作る。
- 秘密値の setter はディスクと Keystore の処理を呼び出し元のスレッドで行う。画面から呼ぶときはメインスレッドを避ける。
- `connectedDebugAndroidTest` が本物の鍵の別名と `secure_store` を使うため、エミュレータで済ませた Amazon 連携が消える。テストから別名とファイル名を差し替えられるようにする。
- 対応下限の Android 8(API 26)のエミュレータで Keystore の実機テストを1回流す(段階0では API 36 でしか確かめていない)。

**段階5(公開準備)**
- バックアップからの除外(`secure_store`、`device`)を、実際にバックアップと復元を行って確かめる(段階0では設定ファイルの目視と lint のみ)。
- タブのアイコン用ライブラリ `material-icons-extended` は更新が止まっている。ベクター画像への置き換えを検討する。アプリのアイコンを用意する。
- Google Play の対象 API レベルの期限に合わせ、targetSdk を 37 へ上げる時期を決める。

## 9. 依頼者にしかできない作業

待ち時間が長い順。どれも Claude は代行しない。

1. Google Play Console のアカウント確認(無ければ登録と本人確認)。
2. Play Console でアプリを作成し、Play アプリ署名を有効化。アップロード鍵(keystore)の作成と保管。紛失すると更新を出せなくなるので、リポジトリの外に置きバックアップを取る。
3. 定期購入 `jp.sellira.sellerlens.pro.monthly` の作成(月額 ¥1,980、7日間無料体験)、ライセンステスターの登録。
4. Google Cloud でサービスアカウントを作り、Play Console で権限を付与。鍵を `wrangler secret put` で登録。
5. AdMob で Android アプリと広告ユニット5つを登録し、リワードの SSV コールバック URL を設定。KV `config-android` へ書き込む。
6. サーバーの本番デプロイの承認。
7. 実機での確認(7章)。
8. Amazon の SP-API アプリ掲載に Android 版の追加申請が要るかの確認(未確認事項)。

## 10. 把握しているリスク

- **共有 Keepa トークン**: 補充は毎分5で、2026-11-23 に残量通知を入れたばかり。Android の無料利用者が増えると、アプリより先にここが詰まる。公開前に Keepa プランの引き上げか Android 側の無料枠の調整を判断する必要がある(判断は依頼者)。
- **二重保守**: 今後の機能追加・仕様変更は iOS と Android の2回作業になる。
- **実機確認の不足**: 低価格機のカメラはピントが弱く、スキャン精度に差が出る可能性がある(未計測)。
- **期限のある更新**: 対象 API レベルと Play Billing Library は毎年の更新期限がある。
- **公開までの待ち時間**: 4.2 の指摘のとおり。
- Android 版は、アンインストールすると保存した秘密値(Amazon 連携のトークン、Keepa キー)と Keystore の鍵が消える。iOS は Keychain に残るため再インストール後も連携が続くが、Android では連携をやり直すことになる。

## 11. 作り手に任せること

- ファイル・クラスの細かい分割と命名(5.2 の対応関係を保つ範囲で)。
- Compose の画面構成、アニメーション、Material 3 部品の選び方(iOS の情報量と操作手順を保つ範囲で)。
- スキャナーの細かい調整値、グラフ描画の実装方法。
- サーバーの関数分割、資格に入れる項目の名前、暗号化した戻りの符号化形式(6.1 / 6.3 の境界を守る範囲で)。
- 各ライブラリの具体的なバージョン(着手時点の最新安定版。公式ドキュメントで確認する)。

設計の変更が必要になった場合(この文書と矛盾する、新しい依存や外部サービスが要る、iOS 向けの挙動に触れる)は、実装せずに報告する。
