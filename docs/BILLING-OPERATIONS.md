# Pro購入検証の運用

2026-09-10: 検証Workerで実機Sandbox購入・復元・OCSP・Pro反映を確認後、本番へ購入検証を反映。本番health/sessionは200、不正購入証明は400。通知V2 URLは本番/Sandboxとも登録済みで、Appleテスト通知の配送SUCCESSを両環境で確認。

本番コードVersion: `c09e45c4-f026-477e-89e8-2241ca5800c1`（その後署名キー設定を更新）。本番署名設定でsession503が発生したため、セッション未発行の段階で本番専用乱数キーをJSON形式で再登録し、session200を確認。既存変数を消さないよう`keep_vars: true`を設定。

配布準備: 1.0.1 / build10、Releaseは保存済み検証URLを使用せず本番URL固定。StoreKit ConfigurationはNone。

## 検証サーバー（2026-09-10公開）

- URL: `https://barcode-sedori-api-staging.saastids2025.workers.dev`
- 設定: `server/wrangler.staging.jsonc`。デプロイは `cd server && npx wrangler deploy --config wrangler.staging.jsonc`。
- 初回コードデプロイVersion: `fb831f10-3cec-49ee-8f78-36a1900c9015`（その後Secretsを登録）。4つのDO名前空間は本番と独立。本番ドメイン・KVは参照しない。追加変数は`keep_vars: true`で保持。
- `/health` 200、`/api/billing/session` 200でセッション発行成功。発行セッション付きの不正購入証明は400 `invalid_purchase`で拒否。
- 本番Workerの購入設定5項目は登録確認済み。ダウンロード済みApp内課金キーと登録済みKey ID/Issuer IDで、Apple Sandbox通知履歴APIへの認証に成功（ローカルから確認、秘密値・通知本文は出力せず）。
- ユーザーの明示承認を受け、Apple課金キー3項目と検証専用BILLING_TOKEN_KEYS/BILLING_TOKEN_KEY_IDの計5項目を登録済み。署名鍵IDは`staging-v1`、鍵は32バイトの暗号学的乱数から生成。本番署名鍵・Amazon秘密情報はコピーしていない。
- Keepaキー・Amazon OAuth開始設定は未登録。まず購入・復元・Pro資格とquotaを検証する。商品検索も試す場合は外部API設定の追加が必要。

実機ではXcodeのStoreKit ConfigurationをNoneにしてRunし、アプリの「設定 → サーバー設定」（DEBUG限定）に上記URLを入力する。検証WorkerのSecrets登録後にSandbox購入を試す。終了後は `https://api.sellira.jp` へ戻す。

2026-12-11 再デプロイ: `main`(`d9e4c89`)をステージングへ出した(Version `9103759b-fc45-498c-9880-e2018e4a5c30`、前は `f6c648e6-4240-48a6-a88d-23d5da0ccd1b`)。`/health` 200、`/api/ads` は空の設定で200(`platform=android` も同じ)、`/api/billing/session` は iOS の形で200、Android の形は503 `billing_unavailable`。Secrets は5つのまま(課金用のみ)で、Google Play 用は未登録。本番は未デプロイ。

Sandbox通知URL候補: `https://barcode-sedori-api-staging.saastids2025.workers.dev/api/apple/notifications`。App Store Connect側への登録、通知配送、実購入、オンライン証明書確認は未実施。

## 設定と公開前確認

App ID `6801570852` / Bundle ID `jp.sellira.sellerlens` / 商品 `jp.sellira.sellerlens.pro.monthly`。
App Store Connect APIでFamily Sharing無効、Billing Grace PeriodはProduction/Sandboxとも無効を確認。
将来Grace Periodを有効にした場合もAppleのstatus=4と猶予期限で判定する。

Worker Secretsへ次を設定する。値や.p8ファイルをGit・チャット・ログへ載せない。

| Secret | 値 |
|---|---|
| `APPLE_IAP_PRIVATE_KEY` | ユーザとアクセス → 統合 → App内課金で発行した.p8の内容 |
| `APPLE_IAP_KEY_ID` | 上記キーのKey ID |
| `APPLE_IAP_ISSUER_ID` | Issuer ID |
| `BILLING_TOKEN_KEYS` | `{"v1":"専用の暗号学的乱数64文字以上"}`。Apple/OAuthの鍵と共用しない |
| `BILLING_TOKEN_KEY_ID` | `v1`など現在の発行鍵ID |

`wrangler secret put NAME`の標準入力で登録する。秘密値をシェルの引数に書かない。
秘密鍵未設定時は購入検証を503で拒否する。無料のAPIは引き続き利用できる。

公開の前に、実キーとSandbox取引で署名・OCSP確認・購読照会を通すこと。端末で新規購入、復元、別端末復元、更新、解約後の残期間、返金、通信障害からの復帰を確認する。
本番公開前の動作確認を完了するまで、この変更を本番へデプロイしない。
サーバー切替と新しいiOSビルドの配布を合わせる。公開中の旧ビルドは新しい購入検証APIに対応していない。
ユーザーの指示により自己申告Proへの案内・観測モードは追加していない。新サーバーは旧ヘッダーを無条件で信用しない。

## APIと保存

- `POST /api/billing/session`: サーバー署名付き匿名セッション（1年）とappAccountToken用UUID。
- `POST /api/billing/verify`: `X-Billing-Session`、JSON `signedTransaction`。Apple署名を検証して最新購読状態を照会。
- `POST /api/billing/refresh`: 同じセッションとJSON `refreshToken`。15分以内の検証済み状態を再利用。
- 通常API: `Authorization: Bearer <accessToken>` と `X-Billing-Session`。利用資格は最長15分、既知の購読・猶予期限を超えない。
- `POST /api/apple/notifications`: AppleのJSON `signedPayload`。署名検証と永続保存後に200。処理失敗はエラーで再送を促す。

App Store ConnectのProduction/Sandbox通知URLは `https://api.sellira.jp/api/apple/notifications`、V2で登録・読み戻し確認済み。登録直後は4040007が返ったが、その後本番・Sandbox両環境のテスト通知配送SUCCESSを確認。
通知による取消後も発行済み利用資格は最大15分残る。通常APIでDOを毎回照会しない設計上の上限。

購読DOのキーは環境とoriginalTransactionId。JWSはサーバー永続保存せず、検証済み購読の最小状態を保持。
通知は再照会して反映し、古い署名日時で新しい状態を上書きしない。返金確認時は再照会障害中でも保守的な状態を保存し、暫定Proを発行しない。
購読データは終了後90日で削除。通知UUIDは更新処理時に30日超を除去し、購読DO自体の削除でも消える（30日ちょうどの物理削除ではない）。生JWS・セッション・秘密鍵のログ出力は実装していない。
Apple障害中は検証済み状態だけを最終照会から最大24時間再利用。ただし既知の購読期限を超えず、新規未検証・取消済み・通知再確認待ちには適用しない。

IP単位20回/分、セッション単位10回/分、本文64KiBの上限。DO障害時は購入・利用資格を発行しない。
TestFlight/審査のSandboxも署名検証し、検証済みのSandbox購読はProduction購読と同じPro利用資格として扱う。購入検証・更新APIには既存のIP単位およびセッション単位のレート制限があり、検索・グラフの共有100回/UTC日のSandbox予算は設けない。Xcodeローカル署名とDEBUGのPro強制は本番APIの購入証明にならない。

## 鍵更新・通知漏れ・復旧

- 署名鍵を更新するときは`BILLING_TOKEN_KEYS`へ新旧両方を入れ、`BILLING_TOKEN_KEY_ID`を新鍵へ変更。旧鍵を消すと旧セッションも失効し、StoreKit証明による再同期が必要。鍵漏洩時は旧鍵を即時削除する。
- 通知漏れは15分後の資格更新でApple再照会して補完する。Apple公式ライブラリの`getNotificationHistory`で期間を絞って取得し、各`signedPayload`を同じ通知エンドポイントへ再送できる。通知内容やJWSを公開ログに残さない。通知履歴の自動回収ジョブは今回追加していない。
- DO保存障害は503。通知を200で握り潰さない。復旧後にAppleの再送または通知履歴から再処理する。
- iOSは購入同期をKeychainへ保存できた後にfinishする。失敗時は未完了取引/currentEntitlementsから再試行する。起動・前面復帰・購入の復元・API利用が再確認の契機。
- 認証401時の自動再送はGETだけ1回。Amazonへの出品POSTは自動再送しない。
- ロールバック時は購読DOを削除しない。旧サーバーコードへ戻すと自己申告Proの脆弱性が再開するため、通常の障害フォールバックとしては行わない。

## Google Play(Android版・2026-12-09追加、2026-12-11 本番デプロイ済み・2026-12-23 Secrets 登録済み)

状態: 2026-12-11 に本番の Worker へデプロイ済み(Version `0c352d95-cd21-41f8-b14c-7619457161ab`、前は `a2f47f16-f55b-4f9d-a195-42bcd0559c69`)。Secrets 2つは 2026-12-23 に本番へ登録済み。Android の形のセッション作成は200、でたらめな `purchaseToken` の検証は400 `purchase_not_found`(Google が鍵を受け入れ、購入が無いと答えた)を確認。KV `config-android` は 2026-12-24 に作成済み。実際の購入の照会・承認の確認は未実施。`subscriptionState` のうち `ACTIVE` 以外(`IN_GRACE_PERIOD`、`CANCELED` など)の列挙名は公式リファレンスで完全には確認できていない。公開前にライセンステスターで実購入し、Proが付与されることを確認すること。

- API: `POST /api/billing/session`(本文 `{"platform":"android"}`)、`POST /api/billing/google/verify`(`X-Billing-Session`、JSON `purchaseToken`)。更新は共通の `POST /api/billing/refresh`。購読DOのキーは `subscription:google:<purchaseTokenのSHA-256>`。purchaseToken(1〜2,000文字)はDOに保存し、更新時の再照会に使う。
- 必要なSecrets(名前のみ。値はGit・チャット・ログへ載せない): `GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL`(サービスアカウントのJSON鍵ファイルの `client_email` の値)、`GOOGLE_PLAY_SERVICE_ACCOUNT_KEY`(同じJSON鍵ファイルの `private_key` の値、つまりPEM本文。JSONファイル全体ではない。JSON全体を貼ると `billing_not_configured` になる)。`wrangler secret put NAME` の標準入力で登録する。どちらかが未設定だと `platform: android` のセッション作成は503(Appleの鍵の有無は見ない)。
- サービスアカウントの権限: Play Consoleの「ユーザーと権限」へサービスアカウントを招待し、対象アプリ(`jp.sellira.sellerlens`)の購読の閲覧と承認(acknowledge)に必要な権限(「売上データの表示」と「注文と定期購入の管理」。セラーレンズだけに付ける)を付与する。権限の反映には時間がかかることがある。Google Cloud側ではAndroid Publisher APIを有効にする。購入は未承認だと3日で返金されるため、サーバーが有効な購読を初回照会時に承認する。
- 鍵の更新: Google Cloudで新しいJSON鍵を作成して `GOOGLE_PLAY_SERVICE_ACCOUNT_KEY` を登録し直し、購入検証が通ることを確認してから旧鍵を削除する。鍵が漏れた場合は即時に旧鍵を削除する。
- 撤退手順: 購読の検証はSecretsが無いと更新(refresh)も503になるため、Androidの有効な購読者がいる間は止められない。先にAndroid版の販売を止め、既存の購読がすべて終了するのを待ってから、2つのSecretsを削除する(`platform: android` のセッション作成が503になる。Apple向けは影響なし)。購読者がいる間にSecretsを削除すると、refreshが503になり、有料のAndroidユーザー全員が最長15分でProを失う。購読DOの `subscription:google:*` は90日の保持期限で消える。Play Consoleでサービスアカウントの権限も外す。
- 障害時: Googleへ照会できない(`google_unavailable`: 5xx、通信失敗、タイムアウト)場合は、検証済みの状態を最終照会から最大24時間まで暫定で返す(Appleと同じ)。未検証の購入は503 `billing_unavailable`。トークンエンドポイントの400/401(鍵とメールの不一致、削除済みの鍵、時計のずれなど)とPlay APIの401/403は `billing_not_configured`(503)になり、24時間の暫定期間は適用されない(誤った鍵・差し替え後の鍵ではAndroidの購読者が保護されない)。診断ログは `google_token`(トークンエンドポイント)と既存の `google_subscription_api` に、失敗種別とHTTPステータスだけが出る(本文・鍵・メールは出さない)。鍵が漏れた場合は、鍵の削除に加えてサービスアカウント自体を無効化する(発行済みのアクセストークンは最長1時間有効なまま残る可能性がある。未確認)。
- 既知のリスクと検証回数の上限: 未検証の purchaseToken でもリクエストごとにGoogle APIへの照会が1回発生する。`POST /api/billing/google/verify` だけに次の上限を課す(定数は `server/src/billing/service.js` の `GOOGLE_VERIFY_*`): 共有のIP単位20回/分(生のアドレス単位)、セッション10回/分、ネットワーク(IPv6は/64)単位10回/分、全体300回/分と50,000回/日。超えると429 `billing_rate_limited`。数値は実トラフィックにも、Googleの実際のクォータにも合わせていない(クォータは確認できていない)。全体の上限に達すると新規の検証は429で止まるが、`/api/billing/refresh` には新しい上限を課していないため既存購読者の更新は動き続ける。不正な purchaseToken(空・文字列以外・2,001文字以上)はセッション・ネットワーク・全体の枠を消費しない。Googleが拒否したトークンは何も保存しない(照会に成功したときだけ purchaseToken を保存する)。
  - Android アプリは、起動時と、前面復帰のうち直近 15 分以内に Pro を確認していないときに verify を呼ぶ(下の「Android アプリ側の動き」)。上限値は公開前に見直す。

### Android アプリ側の動き(段階3・2026-12-10追記)

- purchaseToken をサーバー(`POST /api/billing/google/verify`)へ送る時点: 購入の直後、アプリの起動時、前面復帰時(`MainActivity.onStart`)、「購入を復元」、Play からの購入の通知(`PurchasesUpdatedListener`)。Play が返す有効な購入だけを送る(期限切れの購入は Play が返さない)。無料利用者の検索のたびには Play へ問い合わせない。
- 確認待ち: Play 側で支払いが保留中(PENDING)の購入だけがあるときはサーバーへ送らず、Pro にしない。サーバーに届かない・429・503 のときは直前の状態を保ち、購入直後なら 2・5・10 秒、再確認なら 3 秒で再試行し、それでも失敗したら画面に「確認待ち」の注記を出す。購入ボタンは確認待ちの間は押せない(二重購入を避ける)。
- 承認(acknowledge)はサーバーだけが行う。アプリは `acknowledgePurchase` も `consume` も呼ばない(未承認のまま3日で返金されるため、サーバーの承認が動かない間は購入が取り消される)。
- 資格の保存先: セッション・アクセス用トークン・更新用トークン・サーバーが最後に返した `pro` を、サーバー URL ごとのキー(`billing.credentials.v1.<URL>`)で `SecureStore`(Android Keystore で暗号化、バックアップ対象外)に保存する。Pro 表示はこの `pro` だけで決め、Play の購入情報だけでは Pro にしない。
- Pro でない応答(`pro: false`)では更新用トークンを保存しない(失効後に API のたびに更新を試みて 429・503 で無料の検索まで失敗するのを避ける。設計書 8.4)。回復は起動・前面復帰・復元のときの Play への照会で行う。Play が「購入なし」と答えたときは、資格のトークンを消して Pro でない状態にする(session と appAccountToken は残す)。確認の応答が 401 のときは保存を消して新しいセッションで1回やり直し、やり直しも失敗すると、保存が無いまま Pro でない状態になる(保存に失敗したときも保存を消して Pro でない状態にする)。
- 前面復帰の再確認の間引き(2026-12-10 全体レビュー): 起動後の最初の再確認、購入、復元、購入の通知は必ず verify を呼ぶ。前面復帰(と起動時の再確認)は、Play が返した purchaseToken がこのプロセスで最後に確認に成功したものと同じで、その応答が Pro で、確認から 15 分未満なら verify を省く(メモリだけに持つ。サーバーが Google へ照会し直す間隔が 15 分のため)。Play が「購入なし」「確認待ちだけ」と答えたとき、確認に失敗したとき、`pro` が false になったときは覚えた内容を捨てる。失効の反映は最大 15 分遅れる。
- 401 の扱い(同): verify が 401 のときは、保存を消し、新しいセッションで 1 回だけやり直す(`pro` はやり直しが失敗するまで変えない)。更新(refresh)が 401 のときは、保存を消して Play に問い合わせ直し、Pro になれなければ非 Pro にする。やり直しが成功する場合に、一瞬だけ無料扱いになって広告が動くのを避けるため。

### デプロイ前に必要な作業(2026-12-11 時点: 本番デプロイは済み。Secrets は 2026-12-23、config-android は 2026-12-24 に実施済み)

公開までの全体の順序と、依頼者が Play Console・AdMob・Google Cloud で行う操作は `docs/android-release-guide.md` にまとめてある(この節の項目は、Secrets の登録が行9、ステージング・本番のデプロイと `config-android` とキャッシュルールの確認が行4、購入の確認が行10に当たる。順序はこの節の並びと違い、手順書は本番を先に出す)。

- 2つのSecretsを登録する。
- Play Consoleでサービスアカウントに購読の閲覧と管理に必要な権限を付与し、Google CloudのプロジェクトでGoogle Play Android Developer APIを有効にする(権限名は `docs/android-release-guide.md` の行9。2026-12-23 に画面で確認)。
- ステージングでライセンステスターの購入を使い、次を確認する: 購入でProになり承認(acknowledge)される / 15分後のrefreshでもProが続く / 支払い失敗後の猶予期間中もProが続く / 解約後に期限が切れたらProでなくなる。
- Android版の公開前にKVのキー `config-android` を作る(2026-12-24 に作成済み)。
- Cloudflareのキャッシュルールが、クエリ文字列を無視して `/api/ads` を配信していないことを確認する。
- 実際のAmazonで、4要素のOAuth `state`(約250文字)が往復で保たれることを確認する。
- sidと購入の `obfuscatedExternalAccountId` の一致は要求しない(再インストール後の復元でsidが変わるため。Appleと同じ扱い)。

## 審査用コード(Android)

Google Play の審査担当者が、購入しないで Pro を確かめるためのコード。設計は `docs/superpowers/specs/2026-12-23-review-access-code-design.md`。

iOSの開発用ビルド(Debug)でも、設定の「開発者向け」から同じコードを使える(2026-12-28)。App Store版(Release)には含めない(App Review 3.1.1)。

状態: 2026-12-23 に本番の Worker へデプロイ済み(Version `8e463112-bbe6-4b02-a5f6-961773006760`、前は `fdecc9d1-4def-42cd-a106-ae630a6071f2`)。`REVIEW_ACCESS_CODE` は 2026-12-24 に持ち主が登録済み(Google Play の Secrets 2つも登録済み)。登録後に、仮のコードの引き換えは400 `invalid_code`、セッションなしは401を確認。**本物のコードで Pro になることは未確認**(下の手順4。設定が短すぎる場合も同じ400になるので、仮のコードでは見分けられない)。

- API: `POST /api/billing/code/redeem`(`X-Billing-Session`、JSON `code`)。成功の応答は `/api/billing/google/verify` と同じ形。違うコード・未設定・短すぎる設定は400 `invalid_code`、セッション不正は401 `billing_unauthorized`。
- 回数の制限: IP単位20回/分、セッション10回/分、正しいコードは全体で1つのコードにつき1日50回(`server/src/billing/service.js` の `REVIEW_CODE_GLOBAL_PER_DAY`)。超えると429 `billing_rate_limited`。更新は1日50回に数えない。
- 利用証: `provider: 'review'`。`POST /api/billing/refresh` は、利用証のコードがいまの設定と一致するときだけ更新し、交換後・削除後は400 `purchase_not_found`。
- Secret: `REVIEW_ACCESS_CODE`(1つだけ)。値はリポジトリ・アプリ・文書・チャット・ログへ載せない。`wrangler secret put REVIEW_ACCESS_CODE` の標準入力で、持ち主が登録する。
- コードの形: 乱数で作る英大文字と数字16文字以上。紛らわしい `0 O 1 I L` は使わない。読みやすいように4文字ごとに `-` を入れてよい(照合の前に英数字以外は除き、大文字・小文字と全角・半角は区別しない)。`-` などを除いて16文字未満の設定は無効になる。
- 作り方と登録(持ち主が自分のターミナルで行う。画面には何も出ず、クリップボードに入る):
  1. `LC_ALL=C tr -dc 'ABCDEFGHJKMNPQRSTUVWXYZ23456789' < /dev/urandom | head -c 16 | fold -w4 | paste -sd- - | pbcopy`
  2. パスワード管理アプリなどに貼って控える。
  3. コードをコピーした状態で、`cd server` のあと `V=$(pbpaste) && [ ${#V} -eq 19 ] && printf %s "$V" | npx wrangler secret put REVIEW_ACCESS_CODE` を実行する(本番の Worker に入る。`-` を入れて19文字でなければ何も送らない)。
  4. **登録や交換のたびに、アプリの設定でそのコードを入れて Pro になることを確かめる。** 貼り付けが欠けて16文字未満になっても `wrangler` は成功と出るが、サーバーは全部の入力を拒否し、ログでは打ち間違いと区別できない。交換のときは、前のコードが通らないことも見る。
- 交換の手順(漏れた疑いがあるとき): 上の手順で新しいコードを作って `REVIEW_ACCESS_CODE` を上書きし、同じ日に Play Console の「ログインの詳細」のコードも直す。交換すると、前のコードで使っていた端末は全部 Pro が終わり、入れ直しになる。漏れたことを自動で気づく仕組みは無い。1日50回の上限に達すると審査担当者も使えなくなるので、そのときは交換する(回数はコードごとに数えるので、新しいコードは当日から使える。日の区切りは UTC)。
- やめ方: `REVIEW_ACCESS_CODE` を削除する。新しい入力と更新が失敗し、使っていた端末のサーバー機能は最長15分で止まる。

## プライバシー説明の更新

本番反映時はプライバシーポリシーの「端末識別子は無料枠管理にのみ使用」という説明と区別して、購入検証用の匿名セッションおよび購読状態のサーバー保存を追記する。記載案:

> Proプランの購入・復元と利用資格の確認のため、Appleから提供される取引識別子、商品識別子、購読の有効期限・取消状態、および匿名の利用識別子を処理します。匿名のセッション資格は端末のキーチェーンに保存します。サーバーでは購読状態を有効期間中と終了後90日間保持し、利用資格の確認と不正利用防止に使用します。Apple IDのメールアドレスや決済カード情報は取得しません。

この文面は下書き。サイト側のポリシーには、2026-12-23 に Google Play と共通の文で反映済み(https://sellira.jp/privacy/ )。

## 再現できる検証

`cd server && npm test`。

iOS同期クライアント（ネットワーク・Keychainをテスト専用実装へ置換）:

```
swiftc -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache ios/BarcodeSedori/Sources/API/BillingClient.swift ios/tests/BillingClientTests.swift -o /tmp/sellerlens-billing-client-tests
/tmp/sellerlens-billing-client-tests
```

開発用ビルド限定の分岐(審査用コード)は `-D DEBUG` を付けて確かめる。

```
swiftc -D DEBUG -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache ios/BarcodeSedori/Sources/API/BillingClient.swift ios/tests/BillingClientTests.swift -o /tmp/sellerlens-billing-client-tests-debug
/tmp/sellerlens-billing-client-tests-debug
```

WorkersでのApple署名検証・API JWT署名:

```
cd server
npx wrangler dev --config test/worker/wrangler.json --local --port 8793
curl http://127.0.0.1:8793
```

6項目すべてtrueを確認。テストルート証明書を使うため、このテスト用Workerは絶対にデプロイしない。
これは証明書チェーンと署名の実行互換性試験であり、実際のSandbox・Apple API権限・OCSPのネットワーク試験の代用ではない。
本番バンドルは `npx wrangler deploy --dry-run` で検証する。
