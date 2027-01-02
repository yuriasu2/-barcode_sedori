# セラーレンズ

Amazonせどり向けの仕入れリサーチiPhoneアプリです。店頭で商品のバーコード(ISBN/JAN)をかざすと、Amazonでの価格一覧・価格とランキングの推移グラフ・見込み利益をその場で確認でき、そのまま仕入れリストへ追加して Amazon へ出品するところまで行えます。

Android 版は段階5 まで実装済みです(検索・バーコードと OCR のスキャン・価格推移グラフ・履歴・設定・お知らせ・Pro 課金・広告・行動計測・レビュー依頼・Amazon 連携・Keepa 連携・オファー一覧・利益アラートに加え、出品の設定・仕入れフォーム・仕入れリスト・CSV 書き出し・出品制限バッジ・一括出品。公開準備として署名付き AAB・アイコン・Android 8 のエミュレータでの確認・依頼者向けの公開手順書 `docs/android-release-guide.md` も済み)。アプリは未公開です。実機・本番サーバー・本物の Amazon での購入・広告・計測・出品の確認はまだ済んでいません。

このリポジトリには、iOSアプリ本体、Android アプリ(未公開)、バックエンドAPI(Cloudflare Workers)、App Store Connect 用の補助ツール、デザイン素材、設計・運用ドキュメントが入っています。

> 状態は 2026-10-23 時点です(Android 版の記述は 2026-12-11 時点)。コードとドキュメントが食い違う場合はコードを正としています。

## 概要

| 項目 | 内容 |
|---|---|
| アプリ名 | セラーレンズ(旧「アマレンズ」、さらに前は「バーコードせどり」。2026-08-14 に改名) |
| 配信状態 | App Store で公開中。App ID `6801570852` |
| Bundle ID | `jp.sellira.sellerlens`(`ios/BarcodeSedori/project.yml`) |
| バージョン | `project.yml` 上は 1.0.6 (build 33、App Store は未提出)。1.0.5 (build 31) は 2026-12-30 に App Store の審査へ提出・審査待ち。App Store で公開中なのは 1.0.4 (build 28) |
| 対象OS | iOS 16.0 以上、iPhone 専用(`TARGETED_DEVICE_FAMILY: 1`)、縦向きのみ |
| 運営 | sellira(LP: https://sellira.jp/sellerlens/ ) |
| API | https://api.sellira.jp(Cloudflare Workers、Worker 名 `barcode-sedori-api`) |
| 主な外部サービス | Keepa API、Amazon SP-API(Login with Amazon で認可)、App Store Server API、Google Play Billing(Android)、Google AdMob、PostHog |
| プライバシーポリシー | https://sellira.jp/privacy/(LP と一緒に別リポジトリ `sellira-site` で管理) |
| 連絡先メール | `support@sellira.jp`(Cloudflare Email Routing で運営者の Gmail へ転送。受信のみ) |

## 主な機能

凡例: 「Pro」は有料プラン限定、「要連携」は Amazon 連携(SP-API の OAuth 認可)が必要。無印は無料で使えます。

### 検索・価格確認

| 機能 | 内容 | 条件 |
|---|---|---|
| バーコードスキャン | EAN-13(ISBN-13 / JAN)を読み取り検索。iOS は超広角・メイン・望遠をまとめたカメラを使い、2本指のピンチで拡大できる(上限は望遠がある機種で望遠の2倍、無い機種で5倍。拡大中は倍率を表示し、読み取り後も保ち、カメラが止まると1倍に戻る)。オートフォーカスできる超広角がある機種の1倍は超広角+2倍相当が既定で、設定の「カメラの自動切り替え」をオンにすると近くは超広角・離れたら広角(メイン)へ自動で切り替わる。それ以外の機種の1倍は広角(`Scanner/ScannerView.swift`、倍率の計算は `Scanner/ScannerZoom.swift`) | 無料(1日の無料枠あり) |
| OCR検索 | 印字された ISBN / JAN の数字をカメラで読み取る。バーコードが汚れていても使える | 無料は1日1回(商品が見つかったときだけ消費)、Proは無制限 |
| 手入力検索 | 検索欄から入力。10桁 ISBN は13桁へ自動変換 | 無料枠を消費 |
| 価格表示 | 新品・中古・Amazon 本体の価格、ランキング、定価、発売日。iOS の商品詳細と仕入れ内容は、JAN・ランク・ブランドと定価・発売日・検索日(仕入れ日)の3行2列で表示(ブランドは無ければ「-」)。日本の Keepa の最安値は送料込み | 無料 |
| 出品者ごとの価格一覧(オファー) | 新品・中古の出品者別価格を送料込みの安い順に表示(iOS はカートを獲得している出品の金額の左に `㋕`)。未連携の場合は簡易価格とぼかした見本で連携へ誘導 | 要連携(無料プランでも可) |
| 価格カードの粗利(iOS) | 検索タブの新品・中古カードの見出しに「新品(19人) 粗利 1,005円」と表示。粗利は送料込み価格−手数料(税込み。仕入れ値は引かない)で、最初は最安値、行を押すとその価格で計算して白線で囲む。設定 → 検索の「粗利からFBA手数料も引く」(既定オフ。出品の「FBAを利用」とは連動しない)をオンにすると FBA 手数料も引く。商品詳細は上の商品カードの画像・タイトルから開く | Amazon 連携中は無料・Pro とも実額。未連携は最安値だけの概算(「約」) |
| Keepa グラフ | 価格(Amazon/新品/中古)とランキング、出品者数(新品/中古/コレクター)の推移。期間は 1週間/1ヶ月/3ヶ月/1年/全期間 | 無料は無料枠を消費、Proは無制限 |
| リンクボタン | 仕入れリストへ追加・Amazon・メルカリ・価格.com・楽天市場・Yahoo!ショッピング・ヤフオク・ラクマ・Keepa の9種から選んで並べ替え。アプリ内ブラウザで開く | 無料(Android は仕入れリスト追加のみPro) |
| 検索クールダウン | 共有 Keepa キーを使う検索は7秒、Amazon 連携済み(または Pro で自前 Keepa キー設定済み)は1秒 | - |

### 履歴

- 直近5,000件までのスキャン履歴を端末内に保存(100件ずつのファイルに分割し、ページ単位で読み込み。`Store/HistoryChunkStorage.swift`)。
- 履歴から商品詳細を開くと、保存済みのグラフを通信なしで再表示。グラフは最大5,000ファイルまで端末に保存(`Store/GraphArchive.swift`)。検索では、受け取ってから24時間以上たった保存グラフは取り直す(取り直せなければ保存分を表示)。
- 各行の商品画像の下に、直近1年のランキング推移ミニグラフ(保存済みグラフから描画。API 通信も無料枠消費もなし)。
- 検索、複数選択での削除、仕入れリストへの一括追加(Android はPro)、設定からの全削除。
- 利益アラートに該当した商品は緑枠で表示。

### 利益アラート(Pro)

ランキング、粗利益(仕入れ額を入力)、出品者数(新品/中古の閾値)、定価超えの4条件を AND で組み合わせ、対象コンディション(新品/中古/両方)を選べます。該当するとスキャン結果に緑の枠とバナーを出し、振動します。振動はスキャン成功時の振動(無料)とは別の設定です(`Models/ProfitAlertEvaluator.swift`)。 粗利益は、最安値から手数料(消費税込み。FBA 利用時の額)と仕入れ額を引いた額です。

### 仕入れリスト・仕入れフォーム(iOS は無料。Android は追加がPro)

- iOS は追加・編集・出品設定(送料・仕入先・SKU・説明文)を無料で使える。一括出品、出品制限の確認、開いたときの価格の取り直しはPro。iOS の危険物・電池の欄はプランに関係なく Amazon 連携中だけ出す(Android は今までどおり)。未連携では欄を出さず、カタログを取得できず何も選ばなかった場合も含めて「未回答」のまま保存する。同じ商品は未出品の項目がある間は追加できず、出品済みだけならもう一度追加できる(iOS)。
- 仕入れタブに未出品/出品済みの2タブ、検索、複数選択(削除・コンディション一括変更・一括出品(Pro))、CSV 書き出し(UTF-8 BOM 付き、自分用データ。Amazon の在庫ファイル形式ではない)。
- 仕入れフォーム: 仕入れ価格・仕入先・コンディション(新品/ほぼ新品/非常に良い/良い/可)・FBA か自己発送か・配送料・発送費用・数量を入力。iOS は入力欄の上に、検索した時点の新品・中古の価格カードも表示する。
- 開いたときの価格の取り直し(iOS のみ。設定「仕入れ内容を開いたとき最新の価格を取得」、既定オン。Pro かつ Amazon 連携中だけ動く): 価格カードと出品者数を最新にする(サーバーのキャッシュがあるため最大5分前の値)。新規追加で自動入力のままの出品価格は入れ直し、手で直した価格・入力中の価格・保存済みの商品の価格は変えずに「最新の最安値」の行からタップで入れる。取り直した値が端末に残るのは保存したときだけ(`Models/PriceSnapshot.swift`)。
- 出品価格の自動入力: 要連携ならオファー一覧の最安値(送料込み)。iOS は同じコンディションの最安値を優先し、無ければ新品/中古の区分全体の最安値を使う(設定「コンディションを問わず最安値を自動入力」をオンにすると区分だけで判断。Android は今までどおり区分だけで判断)。未連携でも Keepa の送料込み最安値(`landedPrices`、無ければ `prices`)にフォールバックして空欄にしない。設定で「最安値から配送料を引いた額」を自動入力することもできる(既定オフ。`Models/ListingModels.swift`)。
- SKU の自動採番: 項目の並べ替えができるフォーマットビルダーと、同一 SKU の二重発行防止(`Models/SkuGenerator.swift`)。
- コンディション別の説明文テンプレート、送料の名前付きプリセット、仕入先リスト。
- 手数料と粗利益の計算は2系統あります。
  - 要連携(Pro 不要。Android のアプリは Pro のときだけ問い合わせる): SP-API の手数料見積り(`GET /api/fees-estimate`)で販売手数料・カテゴリ成約料・FBA 手数料の実額を取得。消費税は FBA 手数料を除いた小計の10%(FBA 手数料は税込みの額で返るため)。基本成約料は0円なら表示しない。
  - 未連携または API 失敗時: アプリ内概算。販売手数料率は Keepa 経路の `feeInfo.referralFeePercent`(カテゴリ別の紹介料率)を使い、無ければ書籍想定の15.4%。成約料140円はメディア系カテゴリ(本・洋書・ミュージック・DVD/ビデオ・PCソフト)のみ計上し、消費税は(販売手数料+成約料)の10%。合計行に「(概算)」と付記する。FBA の場合、iOS は検索応答の手数料表から引き継いだ FBA 手数料の目安を足し、目安が無いとき(履歴からの追加・旧データなど)は粗利益の下に「FBA手数料は含まれていません」と出す。Android は FBA 手数料は概算できない旨を注記する。ただし SP-API が「その商品の見積りを返さない」と答えた場合は概算に逃がさずエラー文言を出す。
  - 検索応答の手数料表 `profitInputs.feeTable`(価格カードの粗利と利益アラート用。計算は `server/src/spapi/fees.js`): 連携中は出品価格を最大20種類まで1回の問い合わせで取得し、超えた分は近い価格から逆算する(`estimated: true`)。FBA 手数料が取れない商品は FBA なしで取り直し、`fba: null` を返す(アプリは「FBA手数料は別」と表示)。未連携は Keepa の料率での概算(本の15%は15.4%に補正、本など以外の750円以下は5%)。

### Amazon への出品(Pro かつ要連携)

- 出品制限の事前チェック(`GET /api/listings/restrictions`)。iOS は検索結果・商品詳細・仕入れフォームで、許可申請が必要な商品にだけ警告マークを出す(仕入れフォームでは押すと解除申請ページを開き、確認に失敗したときは「再確認」を出す)。
- 単品出品と一括出品(進捗表示付き)。Listings Items API の `putListingsItem` を `LISTING_OFFER_ONLY` で呼ぶ(`POST /api/listings`)。FBA は `AMAZON_JP`、自己発送は `DEFAULT`。納品プランの作成はセラーセントラルで行う。FBA出品には危険物規制・電池の申告を送る。iOS は Amazon のカタログ情報から電池の有無(なし・別売り・付属/内蔵)と材質を自動で入れ、電池入り商品もアプリから FBA 出品できる。リチウムイオン系で電池の数・セルの数・電力量(容量)がカタログに無いときは、仕入れ内容で入力して補える(登録済みの値は書き換えない)。Amazon の危険物の登録が「不明」の商品は、利用者が該当するかを選んでから出品する(iOS のみ。自動では「該当しない」にしない)。危険物に該当する商品、電池そのものの商品、ほかの情報が足りないリチウム電池の商品などは、理由を表示してセラーセントラルを案内する。Android は「あり」の商品をアプリから出品できない(未対応)。
- 一括出品で危険物・電池が未回答の FBA 商品(未連携での保存や履歴からの追加・旧データ)は、出品の直前に Amazon の商品情報を確かめる(iOS のみ)。電池・危険物の登録がある、危険物が「不明」、電池を使いがちな種類なのに登録が無い、取得に失敗した、のどれかなら出品せず、仕入れ内容を開いて確認するよう案内する。種類の判定はサーバーの `BATTERY_PRONE_PRODUCT_TYPES`(網羅的ではない)による。
- 一括出品が全件成功したときがレビュー依頼の主トリガー。

### 無料枠・広告・課金まわり

- 無料プランは1日の「無料枠ユニット」で検索・グラフ取得を制限(料金体系の節を参照)。Amazon 連携済みなら検索はユニットを消費しない。
- 広告: AdMob のバナー(検索・履歴・仕入れ・設定の各タブ)と、無料枠を増やすリワード広告。配信設定はサーバーの KV で管理(運用の節を参照)。Pro は広告非表示。
- Pro で自前の Keepa API キーを設定でき(端末の Keychain に保存)、グラフを自分のトークンで取得して待ち時間を短縮できる。
- ATT(トラッキング許可)は、初回起動時にカメラ許可が確定した約1秒後に Apple 標準のダイアログを直接要求する(事前説明ダイアログは審査 5.1.1 の指摘で廃止。`Store/AttPromptController.swift`)。許可しなくても広告は非パーソナライズで表示される。
- お知らせ・障害告知ポップアップ: 起動時にサーバーから取得し、同じ告知は一度閉じると再表示しない。設定タブの「お知らせ」は https://sellira.jp/sellerlens/news/ を開く。
- レビュー依頼(`Store/ReviewPromptController.swift`、詳細は `REVIEW-PROMPT.md`): 累計検索10回かつ起動2日以上、直近5分に失敗・枠切れ・ペイウォール表示・ATT表示が無い、前回依頼から120日以上、直近365日で2回未満、同一バージョンで未依頼、のすべてを満たしたときだけ。起動時トリガーでは無料枠切れの間は依頼しない。
- 行動計測は PostHog(`Store/Analytics.swift`)。型で許可した列挙値しか送れず、ASIN・価格・出品者 ID などの Amazon 由来データは構造的に送れない。セッションリプレイ無効、匿名 ID のみ。

### Android 版の機能(段階5 まで・未公開。`android/`)

iOS 版の仕様に合わせて作っています。違う点は `docs/superpowers/specs/2026-12-09-android-version-design.md` の 8.3 と 8.4 にあります(計画から変えた点は 8.4 が正)。

- **Pro 課金(Google Play Billing)**: 月額の定期購入 `jp.sellira.sellerlens.pro.monthly`。価格と無料体験の期間はコードに書かず、Play の商品情報から読みます(読めないときは価格を出さず購入ボタンを無効にし、「再読み込み」を出す)。Pro かどうかは**サーバーが返した `pro` だけ**で決め、端末の購入情報だけでは Pro 表示にしません(購入直後もサーバーの確認が取れるまで Pro にしない)。購入の承認(acknowledge)はサーバーだけが行い、アプリは呼びません。設定のプラン区画に「購入を復元」と、購入による Pro のときだけ「定期購入を管理」(Play の定期購入の画面を開く)があります。
- **審査用コード**: Google Play の審査担当者が、購入せずに Pro を確かめるためのもの。無料のときは設定のプラン区画に「コードをお持ちの方 (Access code)」の行が出て、正しいコードを入れると Pro になります。コードで Pro の間は「コードで利用中です。料金はかかりません。」と出て、「定期購入を管理」は出しません。Google Play に購入が無くても Pro は続き、サーバー側でコードを交換・削除すると更新できなくなって無料に戻ります。Amazon 連携が要る機能は、このコードでは使えるようになりません。サーバーは 2026-12-23 に本番デプロイ済み、`REVIEW_ACCESS_CODE` は 2026-12-24 に登録済み。本物のコードで Pro になることは**未確認**(`docs/BILLING-OPERATIONS.md`)。
- **ペイウォール**: 画面全体。価格・無料体験・購入・復元・プライバシーポリシー(Android 用の利用規約ページがまだ無いので規約リンクは出さない)。無料枠切れの表示やスキャン・検索の入口の判定から開きます。
- **広告(AdMob)**: 検索・履歴・仕入れ・設定の各タブのアダプティブバナーと、無料枠を使い切ったときの「動画を見てスキャンを続ける」(リワード)。配信設定は `GET /api/ads?platform=android`(KV の `config-android`)で、サーバーが `admob` と指定した枠だけ AdMob、`custom` の枠は自社広告の画像バナーです。リワードの付与は AdMob の SSV(`GET /api/admob/ssv`)をサーバーが検証して行い、アプリは付与がサーバーに届くまで残量を取り直して待ちます。Pro は広告なし。起動直後は最初の購入の確認が終わるまで(上限 3 秒)広告の SDK・枠・リワードの先読みを待たせます(再インストール直後の Pro の利用者に広告を出さないため)。Google Play が一時的に「購入なし」と答えたときは無料として扱われ、広告が動くことがあります。キーボード表示中は検索タブの広告を出しません。広告 SDK は次世代版(`ads-mobile-sdk` 1.7.0)です。
- **行動計測(PostHog)**: 送るのは閉じた型 `AnalyticsEvent` の値だけ(`app_launched`、`search_succeeded`、`paywall_shown`、`pro_purchased`、`quota_exhausted`、`rewarded_ad_watched` など)。検索コード・ASIN・価格・出品者 ID・purchaseToken・エラー文言は型の上で入れられません。デバッグ版は送信せず logcat にイベント名だけ出します。iOS との見分けは PostHog が自動で付ける `$lib` / `$os_name` で行います(独自の `platform` は付けない)。PostHog の SDK が自動で付ける端末系のプロパティと、起動時の設定取得(キーだけを含む GET)は止められません(段階5の Data safety 申告で扱う)。
- **レビュー依頼**: Play のアプリ内レビュー(`review-ktx`)。条件は iOS と同じ値(累計検索10回・起動2日以上・直近5分に失敗や枠切れなどが無い・前回から120日以上・直近365日で2回未満・同一バージョンで未依頼)で、ATT が無いので「ATT 表示から5分」の条件だけ無い。設定の「レビューを書く」は Play ストアのページを開きます。
- **Amazon 連携(SP-API)**: 設定 →「連携」→「Amazon連携」。「Login with Amazon」で Chrome Custom Tabs を開き、サーバーの `/oauth/login`(端末で作った一時の公開鍵 `pk` だけを渡す)→ Amazon の認可画面 → サーバーの `/oauth/callback` と進む。サーバーは結果(refresh token・出品者 ID)を、公開鍵だけで暗号化(P-256 ECDH + HKDF-SHA256 + AES-256-GCM)して `barcodesedori://spapi-auth?v=2&epk=…&iv=…&ct=…` で返す。戻りは画面の無い専用の入口(`LinkCallbackActivity`)だけが受け、暗号化されていない戻りや、連携を始めていない状態の戻り、10分を過ぎた戻りは「認可結果を確認できませんでした」として捨てる。秘密鍵は保存せず連携の間だけメモリに持ち、復号できた値は `SecureStore`(Android Keystore で暗号化、バックアップ対象外)にだけ保存する。「連携を解除」で refresh token を消して連携を無効にする(出品者 ID は再連携の手間を減らすため端末の `SecureStore` に残す)。「接続テスト」(`GET /api/spapi/test`)で確かめられる。機種変更・再インストールで保存が失われたときは、連携画面に再連携の案内を出す。refresh token・出品者 ID・戻り URL はログ・画面・計測に出さない。
- **Keepa 連携(Pro のみ)**: 設定 →「連携」→「Keepa連携」。自分の Keepa API キーを保存し、「接続テスト」で残トークン数を確認できる(`GET /api/keepa-test`)。キーは常に伏せ字で、「保存」を押すまで確定せず、`SecureStore` にだけ保存する。無料のときは鍵つきの行からペイウォールが開く。
- **連携を反映した検索**:
  - 連携済みのとき: 検索は自分の Amazon の枠で行われるため、1日の無料枠は使わず、スキャンの待ち時間は 1 秒(共有の Keepa 枠を使う検索は 7 秒。未連携でも Pro で自分の Keepa キーが有効なら 1 秒。`SearchPolicy.cooldownSeconds`)。ただし**グラフの取得は無料枠を使う**: 端末に無いグラフの取得は1日の無料枠を1消費し、枠が尽きたら通信せず Pro の案内ボタンを出す(端末にあるグラフ=メモリ・保存ファイルは枠に関わらず表示)。
  - グラフ取得の前の待ち時間(`SearchPolicy.graphFetchDelayMs`。iOS の `GraphFetchPolicy` と同じ規則): 前のスキャン開始から7秒未満で次をスキャンしたときだけ、検索結果が出てから7秒待つ。待つ間に別の商品へ移ると通信しない。対象は、連携済みで共有の Keepa 枠を使うとき。つまり Pro かつ自分の Keepa キーが有効な場合**以外**(連携済みの Pro でキー未設定の人も対象)。待たないのは、間隔が7秒以上(ちょうど7秒を含む)のとき、起動後の最初のスキャン、「タップして再読み込み」、端末にグラフがあるとき、未連携のとき、Pro で自分のキーが有効なとき。間隔は手入力の検索と混雑後の再試行もスキャンとして数え、`elapsedRealtime` で測る(`SearchCooldownStore.markScanStarted`)。
  - 未連携のとき: 無料枠切れの表示に「Amazon連携でスキャン無制限」、待ち時間の注記に連携の案内、混雑カードに連携の案内を出す(連携済みの Pro でキー未設定のときの混雑カードは Keepa キー設定の案内)。
- **オファー一覧**: 検索結果と商品詳細に、新品・中古の2枚のパネル。連携済みなら出品者ごとの価格を送料込みの安い順に全件(5行を超える分はパネル内でスクロール、押すと商品詳細へ)。未連携なら簡易価格とぼかした見本と「価格一覧はAmazon連携で表示」(押すと連携画面)。履歴にもオファーを保存する(古い履歴はロック表示)。
- **利益アラート(Pro)**: 設定 →「アラート設定」。ランキング・粗利益(仕入れ額と粗利額)・出品者数(新品・中古)・定価超えの条件を決め、すべて満たしたとき、検索結果のカードと履歴の行を緑の枠で囲み、振動(0.5秒を2回)で知らせる。判定は iOS と同じ(`ProfitAlertEvaluator`)で検索1回につき1回。無料は判定しない。振動はスキャン成功の「バイブレーション」とは別の設定(権限は `VIBRATE` が増えた)。
- **出品の設定(Pro のみ。段階4b)**: 設定タブの「出品」節。出品説明文テンプレート(コンディション別)、SKU フォーマット(部品の「上へ移動」「下へ移動」「削除」ボタンで並べ替え、プレビュー、重複防止)、FBA の既定、配送料を引いた最安値の自動入力、送料設定(配送料・発送費用のプリセット)、仕入先。無料のときは「アプリ内出品はProで」の鍵つき 1 行だけで、Pro でなくなると開いていた下位画面も閉じる。保存は端末内のファイルと設定で、SKU の自由文字・プリセット・仕入先も再起動で残る。
- **仕入れフォーム(Pro のみ)**: 検索結果カードと商品詳細の「仕」ボタンから開く全画面。出品価格・配送料・仕入れ価格・粗利益の明細(手数料の内訳つき)・コンディションと説明・SKU(形式が合わないと注意を出す。保存は止めない)・数量・FBA・仕入れ日・仕入先・メモ。連携済みなら出品制限と手数料の実額(`GET /api/listings/restrictions`、`GET /api/fees-estimate`)を表示し、未連携は「(概算)」と付けた概算の手数料。無料は「仕」に鍵がつきペイウォールへ、追加済みは灰色のチェック。開くたびに新しいフォームで、閉じると通信を止める。
- **仕入れタブ(出品と追加は Pro)**: 未出品/出品済みの 2 つの一覧。タイトル・月/日・JAN で検索でき、選択して削除・コンディション変更・CSV・一括出品、横スワイプで 1 件削除、行を押すと編集フォーム。選択・一括操作の対象は**見えていて選択中**の項目だけ(iOS と違う点)。履歴の選択バーからの「仕入れリストへ追加」(Pro、ASIN なし・追加済みは飛ばす)もある。保存は `files/purchase_list/items.json` で、一時ファイルへ書いて中身をディスクへ確定(sync)してから置き換える(電源断で空のファイルが残らない)。読めないファイルは別名に退避して空で始め、そのとき(退避できず読み出せないときも)最初の 1 回だけ案内のダイアログを出し、保存に失敗したら画面に伝える。Pro でなくなっても中身は残り、編集と CSV は使える(出品と追加は鍵)。
- **Android 8・8.1 の焦点の扱い**: Android 9 より前の OS は、最初の描画と `clearFocus` のあとに最初の入力欄へ自動で焦点を当てて入力状態にする。`ui/common/LegacyInitialFocus.kt` が、API 28 未満のときだけ画面の中身の親を焦点の受け皿にして防ぐ(`MainActivity` と、入力欄のある全画面 `Dialog` = 仕入れフォームに入れてある。API 28 以上では何もしない。`AlertDialog` には入れない)。
- **CSV 書き出し**: 仕入れタブの選択バーから(Pro 不要)。確認のあと BOM つき UTF-8 で書き、Android の共有の一覧から送り先を選ぶ(`FileProvider`、`cache/exports/`)。
- **出品制限バッジ(Pro かつ要連携)**: 検索結果カードの商品名の右に、許可申請が必要な商品だけ警告を出す。確認は検索結果の表示を待たせず、失敗しても何も出さない。
- **一括出品(Pro かつ要連携。段階4b)**: 仕入れタブで未出品の項目を選び、選択バーの出品ボタンから確認を経て 1 件ずつ画面の並び順に出品する(`BulkListingCoordinator`。アプリ全体のスコープで走るので、タブを切り替えても止まらず、進行中は「出品中 i/N」の重ねが戻るボタンも効かず出る)。件ごとに 出品制限の確認 → 価格・SKU の検査 → SKU の重複確認 → 自動生成した SKU を**先に項目へ保存** → 出品、の順で、受理されたら出品済みにする(保存できなければその件は出さない。やり直しても同じ SKU で送るので二重には出品されない)。出品の応答は 60 秒待ち、時間切れは「出品できたか確認できていません」と伝えて未出品のまま残す。**(iOS と違う点)送る直前に項目へ「出品結果未確認」の印(`unconfirmedSubmitSku`)を保存し**、受理(出品済みにすると同時に消す)・`INVALID` の応答・Amazon へ届いていないと言える失敗(400・401・403・429・503、接続できない等)では印を消し、時間切れ・送信後の切断・502・500・解釈できない 200 など届いたかもしれない失敗では残す。印が残った項目は一覧の行に警告つきで「出品結果未確認」と出て(アプリを再起動しても残る)、編集フォームでは数量を変えても SKU を作り直さず「SKUを変えると二重に出品されることがあります」と案内するので、もう一度出品すると同じ SKU で送られる。印と違う SKU では出品せず(「SKUを前回の値に戻してから…」と案内し、印も変えない)、ほかの項目の印と同じ SKU も重複として止める。「送っていない」と扱う 400・401・403・429・503 は、アプリのサーバーの JSON(`error` あり)のときだけで、基盤が返した JSON でない 503 などは届いたかもしれない失敗として印を残す。通信の失敗・401・403・503・429 は**そこで止めて残りを実行しない**(iOS は全件を試し続ける)。終わると結果のダイアログに成功/失敗の件数と失敗の理由(商品名: 理由)が出て、全件成功のときだけ回数を記録して 0.8 秒後にレビュー依頼を試す。計測に送るのは成功の件数だけ。出品に使う価格・数量・説明文・SKU は仕入れフォームで保存した値で、無い値は数量 1・コンディション別テンプレート・「良い」・設定の FBA 既定になる。
- **公開前に残っているもの(依頼者が行う。手順は `docs/android-release-guide.md`)**: 画面は、偽サーバー・エミュレータでの確認までで、実機・本番サーバー・本物の Amazon での確認(本物の出品、Custom Tabs からの自動復帰、振動の体感、TalkBack、Android 8 での Keystore の保存、共有先のアプリでの CSV の文字化けなど)、ストア申請の素材、本番サーバーへの反映(Android 用の課金検証が本番に無い間は Pro の機能を本番で確かめられない)は、手順書の順に行う。iOS と同じにした既知の弱点(コンディション変更でテンプレートが説明文を上書きする、履歴・商品詳細から足した項目は手数料率を引き継がない、スワイプ削除に確認が無い、CSV に数式対策が無い、出品済みの再出品の方法が無い、全件スキップでも「成功0件・失敗0件」が出る、新規の仕入れフォームでコンディションを変えると手で入れた出品価格も自動入力の値で上書きされる(求められないと空になる))は直していない。

## 料金体系

| | 無料 | Pro |
|---|---|---|
| 価格 | 無料 | 月額 ¥1,980(自動更新サブスク)、初回7日間無料体験 |
| 商品 ID | - | `jp.sellira.sellerlens.pro.monthly`(`EntitlementStore.proProductID`) |
| 検索(未連携) | 1日の無料枠ユニット(Keepa 実取得1回=1ユニット。サーバーのキャッシュ命中は0) | 無制限 |
| 検索(Amazon 連携済み) | 無制限(ユニット消費0、待ち時間1秒) | 無制限 |
| グラフ | 未連携は検索直後のグラフは追加消費なし、それ以外の取得は1ユニット | 無制限 |
| OCR | 1日1回(ユニットとは別枠、商品が見つかったときだけ消費) | 無制限 |
| 仕入れリスト(追加・編集・CSV・出品設定) | 使える(Android は追加と設定がPro) | 使える |
| 手数料の実額(要連携) | 使える(Android は概算) | 使える |
| 利益アラート・出品・一括出品・出品制限チェック・Keepa キー設定 | 使えない(鍵表示から課金画面へ) | 使える(出品系は要連携) |
| 広告 | あり | なし |

- 無料枠ユニットの既定値は `server/wrangler.jsonc` の `BASE_DAILY_UNITS=5`(基本)、`UNITS_PER_AD=10`(リワード広告1本あたり)、`MAX_DAILY_UNITS=100`(1日の上限)。実際の値はサーバーの KV(`ADS_CONFIG` の `quota-limits` キー)が優先され、デプロイなしで調整できます。アプリの「無料は1日◯回」の文言は `/api/quota` が返す値から組み立てるため、数値はアプリに埋め込んでいません。
- リワード広告は AdMob の SSV(サーバー側検証)コールバック `GET /api/admob/ssv` が署名検証して枠を加算します。クライアントの自己申告は信用しません。
- 端末識別子は Keychain に保存した UUID で、アプリを再インストールしても無料枠はリセットされません。
- 課金は StoreKit 2。無料体験は App Store Connect で設定した導入オファー(7日間無料)で、期間はアプリに焼き込まず StoreKit から読み取ります。課金画面のボタン内に請求額と無料体験期間を表示します(審査 3.1.2(c) 対応)。
- 購入の検証はサーバー側で行います(`server/src/billing/`)。
  - 端末は購入・復元・起動・前面復帰のたびに署名付き取引(JWS)を `POST /api/billing/verify` へ送り、Apple 公式ライブラリ(`@apple/app-store-server-library` 3.1.0)で署名・証明書チェーン・OCSP を検証したうえで App Store Server API から最新の購読状態を取得します。
  - サーバーは匿名セッション(1年)と、最長15分の署名付き利用資格を発行します。Pro 判定はこの検証済み資格だけを見ます。旧来の自己申告ヘッダー `X-App-Plan` は信用しません。
  - App Store Server Notifications V2 は `POST /api/apple/notifications` で受信します(Production / Sandbox とも登録済み)。
  - 購読状態は `BillingDO` に保存し、購読終了から90日後に削除します。Apple 側の障害時は検証済みの状態を最終照会から最大24時間まで再利用します。
  - Android 版向けに Google Play の購入検証ルートをサーバーへ追加済み(2026-12-11 に本番へデプロイ済み。Google Play の Secrets は 2026-12-23 に登録済みで、Android の形のセッション作成は 200)。`POST /api/billing/session` に `{ "platform": "android" }` を送ってセッションを作り、`POST /api/billing/google/verify`(本文 `purchaseToken`)で Google Play Developer API の購読状態を確認します。返す資格の形は `/api/billing/verify` と同じで、更新は共通の `/api/billing/refresh` です。Apple 向けの挙動・資格の中身は変えていません。
  - 運用の詳細は `docs/BILLING-OPERATIONS.md` を参照してください。

## アーキテクチャ

```
 iPhone (SwiftUI, iOS 16+)
   StoreKit 2 / AdMob / PostHog / Keychain
        |  HTTPS
        v
 Cloudflare Workers  api.sellira.jp  (barcode-sedori-api)
   src/worker.js -> src/routes.js
     |-- KV: ADS_CONFIG  ... config(広告) / notice(告知) / quota-limits(無料枠) / stats:*(広告イベント集計)
     |-- Durable Objects
     |     DeviceQuotaDO     端末ごとの日次ユニットと広告付与
     |     KeepaThrottleDO   共有 Keepa キーのトークン残量推定と適応ブレーキ(グローバルに1つ)
     |     IpRateLimitDO     クライアント IP ごとのレート制限カウンタ
     |     BillingDO         購読状態、通知の重複排除、Apple 照会の直列化
     |-- Cache API (L2) + isolate 内 LRU (L1) ... 検索結果とグラフ生データ
     |
     |--> Keepa API ................ 未連携ユーザーの検索・グラフ(共有キー or 利用者の自前キー)
     |--> Amazon SP-API (LWA OAuth) .. 連携済みユーザーの検索・手数料見積り・出品制限・出品
     |--> App Store Server API ..... 購読状態の照会(Apple からの通知 V2 も受信)
     |--> Google Play (oauth2.googleapis.com / Play Developer API) .. Android の購読照会(本番デプロイ済み・Secrets 登録済み)
     `--> Google (gstatic) .......... AdMob SSV 検証用の公開鍵取得
```

構成図の draw.io ソースは `docs/infra.drawio` にあります。ただし現時点で収録しているのは「SP-API 認可」と「Pro 購入検証」の2図のみで、システム全体の図ではありません(Android 版の Google Play Billing・AdMob・PostHog への線は「Pro 購入検証」の図に、Android アプリ側の認可の経路(Custom Tabs で開き、暗号化した戻りを受ける)は「SP-API 認可」の図に追記しています)。

### Android アプリの構成(課金・広告・計測)

```
 MainActivity ── onStart ──> PurchaseCoordinator.onForeground()
 PurchaseCoordinator   購入・復元・起動時/前面復帰時の再確認・Play からの購入通知を直列に処理(billing/)
   |-- PlayBillingGateway ... GooglePlayBillingGateway(本物)/ DebugFakeBillingGateway(デバッグ専用の偽物)
   `-- ProVerifier = BillingClient ... セッション・資格をサーバーとやり取りし SecureStore に保存
         `-- BillingApi ... 課金の通信3本(/api/billing/session, google/verify, refresh)だけを持つ小さなクライアント
 BillingAuthorizer(api/) ... ApiClient が検索などの API に付ける資格ヘッダーを BillingClient から受け取る
 EntitlementStore(store/) ... 画面が見る isPro。サーバーが最後に返した pro を起動時に復元(デバッグの Pro 強制もここ)
 広告: ads/AdsRuntime.kt(SDK の初期化)/ ui/ads/AdMobBanner.kt(バナー)/ ads/GoogleRewardedAds.kt(リワード)
       ← 広告 SDK(com.google.android.libraries.ads.mobile.sdk)を import してよいのはこの3ファイルだけ
       AdsConfigStore(配信設定の取得・保存)、CustomAdBanner(自社広告)は SDK に触れない
 計測: analytics/Analytics.kt ... com.posthog を import してよい唯一のファイル。AnalyticsEvent の値だけを送る
```

- Amazon 連携(`link/`): `AmazonLinkCoordinator`(連携の開始・戻りの処理・鍵の保持。鍵は連携の間だけメモリ)、`SpApiAuthCrypto`(戻りの復号。JCA の標準部品だけ)、`SpApiAuthCallback`(戻り URL の解析)、`LinkCallbackActivity`(戻り専用の入口。画面を持たない)。連携済みかどうかは `SettingsStore.spApiLinkUsable` だけで決め、画面が別の値から推測しない。
- Pro の資格(セッション・アクセス用トークン・更新用トークン・`pro`)は `SecureStore`(Android Keystore で暗号化、バックアップ対象外)に、サーバー URL ごとのキーで保存します。購入の承認はサーバーだけが行います(`docs/BILLING-OPERATIONS.md` の「Android アプリ側の動き」)。
- 計画から変えた点は設計書 8.4 を参照してください(更新用トークンの保存条件、リワードの付与の基準、広告の初期化の再試行など)。


### バックエンドの要点

| 要素 | 役割 |
|---|---|
| エンドポイント | `GET /health`、`GET /api/search`、`GET /api/graph-data`、`GET /api/quota`、`GET /api/fees-estimate`、`GET /api/listings/restrictions`、`POST /api/listings`、`GET /api/ads`、`POST /api/ads/event`、`GET /api/notice`、`GET /api/admob/ssv`、`POST /api/billing/{session,verify,refresh}`、`POST /api/billing/google/verify`(Android 用・本番デプロイ済み・Secrets 登録済み)、`POST /api/billing/code/redeem`(Android の審査用コード・本番デプロイ済み・コード登録済み)、`POST /api/apple/notifications`、`GET /oauth/login`、`GET /oauth/callback`。ほかに検証用の `/api/spapi/test`、`/api/keepa-test`、`/api/keepa-throttle-demo/*`、管理用の `POST /api/admin/quota-reset`(`ADMIN_TOKEN` 必須)、旧仕様の `/api/graph` |
| 検索の経路 | リクエストに SP-API 認証情報(利用者の refresh token)があれば SP-API 経路(自分の Amazon 枠で取得、無料枠消費なし、オファー一覧と `profitInputs` を同梱)。無ければ Keepa 経路(共有キーまたは `X-Keepa-Key` の自前キー、`history=1` でグラフ用データを先入れ) |
| コード判定 | `server/src/instore/convert.js`。978/979 始まりは ISBN、チェックデジットが正しい13桁は JAN、191/192 始まり(書籍 JAN 2段目)と不正コードは未解決として扱う |
| 認可 | `server/src/billing/service.js` が入口で署名を検証し、Pro 判定を提供。出品系は Pro + SP-API 連携 + 出品者 ID が必須。手数料見積り(`/api/fees-estimate`)は SP-API 連携だけでよい |
| OAuth | `server/src/oauth.js`。state は HMAC-SHA256 署名付きの自己完結トークン(サーバー側に状態を持たない)。完了後は `barcodesedori://spapi-auth` のディープリンクでアプリへ渡し、アプリは `ASWebAuthenticationSession` で受け取って検証後に Keychain へ保存。refresh token はサーバーに保存しない。Android 向け(`/oauth/login?platform=android&pk=<アプリの公開鍵>`)は公開鍵つきの4要素 state を使い、戻りは ECDH(P-256)+HKDF-SHA256+AES-256-GCM で暗号化した `barcodesedori://spapi-auth?v=2&epk=&iv=&ct=` で返す(平文のトークンを URL に載せない。2026-12-11 に本番へデプロイ済み) |
| キャッシュ | L1 は isolate 内の LRU、L2 は Cloudflare Cache API(`server/src/sharedCache.js`)。L2 に載せるのは Keepa 経路の検索結果とグラフ生データのみ。TTL は Keepa 経路の検索30分、グラフ生データ6時間(`GRAPH_CACHE_TTL_MS`)。広告設定・告知・無料枠設定は KV を60秒キャッシュ。ローカルの `wrangler dev` では Cache API が働かない |
| コアレッシング | `server/src/keepaCoalesce.js`。同一商品への同時リクエストを1回の Keepa 取得にまとめる(isolate 内のベストエフォート)。まとめ先が通信切断で打ち切られた場合や10秒たっても終わらない場合は、後から来たリクエストが取り直す |
| Keepa スロットル | `server/src/keepaThrottle.js`。補充レート `KEEPA_REFILL_PER_MIN`(wrangler.jsonc では5)に基づきトークン残量を推定し、枯渇時は待たせず即 `keepa_busy` を返す。枯渇に向かうときは適応ブレーキで無料側を先に遅くする。Keepa プランを上げたら `wrangler.jsonc` の値も更新して再デプロイが必要 |
| IP レート制限 | `server/src/ipRateLimit.js`。共有 Keepa キーを実際に消費する経路と無料枠確認に対し、IP 単位(IPv6 は /64 に丸める)で `IP_RATE_LIMIT_PER_MIN`(20回/分)。DO 障害時は可用性を優先して許可する |
| ステージング | Worker `barcode-sedori-api-staging`(`server/wrangler.staging.jsonc`)。DO は本番と独立で、購入検証の実機確認に使う。本番ドメイン・KV は参照しない |
| 静的配信 | `server/public/` は Cloudflare の assets 設定で配信(`/health`、`/api/*`、`/oauth/*` は Worker が先に処理) |
| ローカル用 Node 版 | `server/src/index.js`(`npm start`)は Render 時代の名残の動作確認用。本番は Workers |

## ディレクトリ構成

```
.
├── ios/
│   ├── BarcodeSedori/
│   │   ├── project.yml            XcodeGen の定義(バージョン、依存パッケージ、Info.plist の元)
│   │   ├── Sources/               App / API / Ads / Models / Scanner / Store / Views
│   │   ├── Resources/             PrivacyInfo.xcprivacy、ja.lproj(日本語ローカライズ)
│   │   ├── Assets.xcassets/       アプリアイコン等
│   │   ├── BarcodeSedori.storekit ローカル StoreKit 構成(通常の実行では None を使用)
│   │   └── BarcodeSedori.xcodeproj  xcodegen で生成(git 管理外)
│   └── tests/                     swiftc 単体で実行する Swift テスト
├── android/                       Android アプリ(Kotlin + Jetpack Compose。段階5 まで実装済み・未公開)
│   ├── app/src/main/              アプリ本体(`api/` 通信、`billing/` 課金、`ads/` 広告、`analytics/` 計測、`store/` 設定・資格・端末識別子、`ui/` 画面とテーマ)
│   ├── app/src/test/              JVM 単体テスト(JUnit 4、MockWebServer)
│   ├── app/src/androidTest/       端末・エミュレータで動かすテスト(Keystore)
│   └── scripts/                   `env.sh`(ビルド用の環境変数)、`fake_server.py`(開発用の偽サーバー)、`make_icon.swift`(アイコン画像の生成)
├── server/                        Cloudflare Workers の API
│   ├── src/                       routes.js、keepa/、spapi/、billing/、各 Durable Object、oauth.js ほか
│   ├── test/                      node:test のテスト(`worker/` は workerd での Apple 署名検証の互換性試験)
│   ├── scripts/notice.js          障害告知を配信/停止する対話式スクリプト
│   ├── public/                    静的アセット
│   ├── wrangler.jsonc             本番設定
│   └── wrangler.staging.jsonc     ステージング設定
├── tools/appstore-connect/        App Store Connect API クライアント(審査状況の確認、メタデータ更新)
├── design/                        ロゴ、アプリアイコン、App Store スクリーンショット、課金画面案、Amazon 掲載用ロゴ、`android/`(Play ストア用の 512px アイコン)
├── docs/
│   ├── BILLING-OPERATIONS.md      購入検証の運用手順
│   ├── infra.drawio               構成図(SP-API 認可、Pro 購入検証の2図。Android の認可の経路と、課金・広告・計測の線を含む)
│   └── superpowers/               機能ごとの設計書(specs/)と実装計画(plans/)
├── appstore-review-reply/         App Store 審査への返信文・審査メモ(提出用テキスト)
├── *.md                           企画書・引き継ぎ書・申請文言案など(主要ドキュメント一覧を参照)
├── render.yaml, DEPLOY.md         旧 Render 構成の名残(現在は使っていない)
└── .claude/, .superpowers/        Claude Code の設定と作業ログ
```

## 開発環境のセットアップ

必要なもの: Xcode(作業機は Xcode 27.1)、XcodeGen(2.46.0 で確認)、Node.js 18 以上、Cloudflare アカウント(デプロイ時)。

### iOS アプリ

```bash
brew install xcodegen
cd ios/BarcodeSedori
xcodegen generate        # project.yml から BarcodeSedori.xcodeproj を生成
open BarcodeSedori.xcodeproj
```

- 新しい Swift ファイルを追加したら、必ず `xcodegen generate` をやり直してからビルドします。
- 実機で動かす場合は Xcode の Signing & Capabilities でチームを選びます(`project.yml` に `DEVELOPMENT_TEAM` を設定済み)。カメラを使うので実機が前提です。
- 実機の Sandbox 購入を試すときは、スキームの StoreKit Configuration を None にします。
- シミュレータを起動せずにビルドだけ確認する場合:

```bash
xcodebuild -project ios/BarcodeSedori/BarcodeSedori.xcodeproj \
  -scheme BarcodeSedori -destination 'generic/platform=iOS Simulator' build
```

- 接続先は Release では `https://api.sellira.jp` に固定です。DEBUG ビルドだけ、設定タブの「サーバー設定」で別 URL(ステージング Worker など)へ切り替えられます。DEBUG には Pro 強制トグルや無料枠リセットなどの開発者向け機能もありますが、`#if DEBUG` で囲んであり Release には含まれません。
- 依存パッケージ(Swift Package Manager): `GoogleMobileAds`(11 系に固定)、`PostHog`(3 系)。

### Android アプリ

必要なもの(この Mac には次を導入済み): Homebrew の `openjdk@17`、`gradle`、cask `android-commandlinetools`。Android SDK は `sdkmanager` で次を入れています: `platform-tools`、`platforms;android-36`、`platforms;android-37.1`、`build-tools;36.1.0`、`emulator`、システムイメージ `system-images;android-36;google_apis;arm64-v8a` と `system-images;android-26;google_apis;arm64-v8a`(対応下限の Android 8 の確認用。展開後 約 3.2GB)。エミュレータ(AVD)の名前は `sellerlens_api36`(Android 16)と `sellerlens_api26`(Android 8)です。

バックアップ・復元の確認(`data_extraction_rules.xml`・`full_backup_content.xml`): アプリを起動した状態で `adb shell bmgr enable true` → `adb shell bmgr transport <local transport>`(API 36 は `com.android.localtransport/.LocalTransport`、API 26 は `android/com.android.internal.backup.LocalTransport`。`bmgr list transports` で確認)→ `adb shell bmgr backupnow jp.sellira.sellerlens` → `adb uninstall` → `adb install` → `adb shell bmgr restore 1 jp.sellira.sellerlens`(`bmgr list sets` が示す番号)。アプリが停止状態(`force-stop` 直後)だと API 26 は「Backup is not allowed」を返すので、先に起動しておく。終わったら `bmgr enable false` と元の transport(`bmgr list transports` の `*`。API 36 は `com.google.android.gms/.backup.BackupTransportService`)へ戻す。復元後は履歴・仕入れリスト・設定が残り、`secure_store.xml`・`graphs-v2`・`app_webview`(広告 SDK の WebView のデータ。自動バックアップの上限 25MB を超えて全体が止まるのを防ぐため除外)は復元されない。Amazon 連携は「再連携が必要です」になる。注意: 復元した直後、アプリを一度も起動しないうちに `adb install -r` で入れ直すと、API 26 のエミュレータでは `files/` が空になった(通常の状態では起きない)ので、復元の確認では入れ直さずそのまま起動する。

```bash
cd android
source scripts/env.sh                  # JAVA_HOME / ANDROID_HOME / PATH を設定(各コマンドの前に必要)
./gradlew assembleDebug                # デバッグ版 APK
./gradlew assembleRelease              # リリース版(R8 で縮小。署名の4項目が local.properties に無ければ署名なし)
./gradlew bundleRelease                # ストア用の AAB(署名・ID・キーが揃っていないと止まる。手順は「リリース手順」)
emulator -avd sellerlens_api36 &       # エミュレータを起動
./gradlew installDebug                 # 起動中のエミュレータへインストール
adb shell am start -n jp.sellira.sellerlens/.MainActivity --ei debugTab 3   # 設定タブで起動(デバッグ版のみ有効)
```

- アプリ ID は `jp.sellira.sellerlens`(iOS と同じ)、minSdk 26、縦向きのみ。依存のバージョンは `android/gradle/libs.versions.toml` の1か所で管理します。
- 接続先は Release では `https://api.sellira.jp` に固定です。デバッグ版だけ、設定タブの「サーバー設定」で別 URL へ切り替えて「接続テスト」(`GET /health`)を試せます。
- 開発用の偽サーバー: `python3 android/scripts/fake_server.py`(127.0.0.1:8787。エミュレータからは `http://10.0.2.2:8787`。依存なし。ただし Amazon 連携の戻り(`/debug/oauth`)の暗号化に Node が要る)。本番の検索は Keepa のトークンと無料枠を使うので、画面の確認には必ずこちらを使います。受け取った要求は標準出力に1行ずつ出ます(計測はイベント名とプロパティのキーだけ。値は出さない)。審査用コード(`POST /api/billing/code/redeem`)は、テスト用の `TEST-CODE-2345-6789` だけを通します(本物のコードではありません)。`/debug/billing?code=off` でコードを無効にし(発行済みのコードの利用証は使えなくなる)、`code=on` で戻します。`mode`・`fail_next` はこの API にも効きます。
- デバッグ版の起動 extra(`adb shell am start -n jp.sellira.sellerlens/.MainActivity …`。デバッグ版のみ有効):
  - `--es debugServerUrl http://10.0.2.2:8787` 接続先。**すべての起動に付ける**(`pm clear` やアンインストールの後は接続先が本番に戻る)。
  - `--es debugSearchCode <コード>` 検索タブでそのコードを検索(接続先が開発機のときだけ有効)。`--ei debugTab 0〜3` タブ。
  - `--es debugFakeBilling trial|notrial|unavailable|pending|cancel|off` 偽の Google Play Billing(`DebugFakeBillingGateway`)。接続先が開発機のときだけ値を返し、「購入あり」はプロセスのメモリにだけ持つ(アプリを起動し直すと購入なしに戻る)。選んだ値は保存され、**反映は次の起動から**(1回目の起動で保存し、もう一度起動する)。
  - `--ez debugForcePro true|false` 画面だけ Pro にする(サーバーは無料利用者として扱う。設定の「【開発用】Proとして扱う」と同じ)。確認後は `--ez debugForcePro false` で戻す。
- 偽の Amazon 連携(Chrome の初回画面を通さない手順): 設定 →「連携」→「Amazon連携」の「Amazonでログイン」で Custom Tabs に渡った `/oauth/login?…` の URL を `adb logcat -d` から取り、手元の `curl`(`10.0.2.2` を `127.0.0.1` に直す)で偽サーバーに一度送って公開鍵を渡す → `curl 127.0.0.1:8787/debug/oauth?mode=ok` が返す戻りの URL を `adb shell "am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE -d '<url>'"` で渡す(`-a VIEW` と短く書くと受け口が見つからなかったので、完全な名前と `BROWSABLE` を付ける)。Chrome の初回画面の「Add account to device」「Use without an account」は押さない。
- 偽サーバーの `/debug/…`(GET。詳細は `fake_server.py` の冒頭コメント): `/debug/graph?fail=1&rich=1`(グラフの失敗・長い履歴)、`/debug/rank?value=N`(順位の差し替え)、`/debug/offers?many=1`(連携済みの検索の新品オファーを8件にする。`many=0` で戻す)、`/debug/notice?level=&id=&url=&long=1&none=1`(告知)、`/debug/billing?mode=ok|expired|429|503|401|notfound&fail_next=N&code=on|off`(課金の応答と審査用コード)、`/debug/ads?mode=custom|empty|unknown|badimage|admob&rewarded=test|none`(広告の設定。`admob` は Google 公式のテスト用バナー、`rewarded=test` で公式のテスト用リワード)、`/debug/quota?units=N`(無料枠の残量)、`/debug/grant?after=N`(リワードの付与。`after` は次の N 回目の `/api/quota` で +5)、`/debug/oauth?mode=ok|tamper|plain|empty_seller`(Amazon 連携の戻りの URL。直近の `/oauth/login` の公開鍵で本物と同じ暗号化をするので Node が要る)、`/debug/listing?fees=ok|unavailable|fail&restricted=0|1&restrictions=ok|fail&submit=ok|invalid|fail|401&delay=N&invalid_asin=<ASIN>`(出品系の応答の切り替え。引数なしで既定に戻す。出品系の 3 本は Pro・連携のトークン・出品者 ID が無いと 403)、`/debug/title?long=1|0`(検索応答の商品名を長くする・戻す。商品名の右のバッジの見た目確認用)。ほかに `GET /oauth/login`・`GET /api/spapi/test`・`GET /api/keepa-test`(`X-Keepa-Key: fake-keepa-key` で成功)、 `POST /api/billing/*`、`POST /api/ads/event`、`POST /api/admin/quota-reset`(`X-Admin-Token` が偽の値のとき)、計測の受け口(`POST /i/v1/analytics/events`)に応答します。
- AdMob は Google 公式のテスト用 ID(アプリ ID・バナー・リワード)だけで確認します。本番の広告ユニット ID はコードにも偽サーバーにも書きません。テスト広告でも、確認に必要な回数を超えてタップしないでください。
- `android/local.properties`(git 管理外)に書く項目は次の7つです。`bundleRelease` 以外は、どれも無くてもビルドは通ります。値はコミットしないでください。
  - `posthog.apiKey`: PostHog のプロジェクトキー。**リリースビルドだけ**に入ります。無いリリースは計測の初期化も送信もしません。デバッグ版は常に送信せず、ログにイベント名だけ出します(`-PposthogDebugHost=http://10.0.2.2:8787` を付けたときだけ、そのホスト=偽サーバーへ送る)。
  - `admob.appId`: AdMob のアプリ ID。無いデバッグ版は Google 公式のテスト用アプリ ID で動きます。**無いリリース版は AdMob の枠もリワードの案内も出さず**(自社広告は出る)、ビルド時に警告を1行出します(テスト用 ID を本番に黙って出荷しないため)。ストア用の `bundleRelease` は、`admob.appId`(Google のテスト用 ID のままも不可)・`posthog.apiKey`・署名の4項目が揃っていないと止まります(`assembleRelease` は止まりません)。
  - `release.storeFile`・`release.storePassword`・`release.keyAlias`・`release.keyPassword`: リリース署名(アップロード鍵)。**`bundleRelease` に必須**。`release.storeFile` は鍵ファイルの**絶対パス**で、鍵はリポジトリの外に置きます(中にあると止まります)。4項目が揃っていれば `assembleRelease` の APK も署名され(`app-release.apk`)、揃っていなければ `app-release-unsigned.apk`。
  - `debug.adminToken`: デバッグ版の「無料枠クォータをリセット」(`POST /api/admin/quota-reset`)用の管理トークン。無いと、そのボタンは薄く表示されて押せません。リリース版には入りません。
- Gradle のプロパティ: `-PminifyDebug` を付けるとデバッグ版も R8 で縮小する(リリースと同じ規則・資源の縮小)。リリース相当の動作(JSON 変換・画像・カメラ・課金・広告・計測)を偽サーバー相手に確かめるときだけ使い、付けなければ縮小しない通常のデバッグ版。`-PposthogDebugHost=<URL>` はデバッグ版の計測の送り先を差し替える(偽サーバーで送信内容を見るとき)。例: `./gradlew installDebug -PminifyDebug -PposthogDebugHost=http://10.0.2.2:8787`。
- デバッグ版は起動引数で接続先を変えられ、保存済みの連携トークン・Keepa キーは接続先が変わってもそのまま送られる。本物の Amazon アカウントでの連携はリリース版で行う。
- `local.properties` は `\` をエスケープ文字として読みます。パスワードに `\` が入っているときは `\\` と書いてください(そのまま書くと黙って別の値になり、署名で「パスワードが違う」と出ます)。
- `android/local.properties` は git 管理外です。`*.jks` と `*.keystore` は、リポジトリのルートの `.gitignore` と `android/.gitignore` の両方で無視します(リポジトリ直下や `server/` に置いても入りません)。ただし、サービスアカウントの JSON 鍵は名前の型が決まっておらず `.gitignore` では防げないので、**リポジトリのフォルダに置かないでください**(変更のたびに自動でコミット・push する運用のため、置くと GitHub に載ります)。署名鍵や SDK のパスをコミットしないでください。

### サーバー

```bash
cd server
npm install
npm test                 # 全テスト
npx wrangler dev         # ローカル実行(npm run dev:cf でも可)
```

- 本番へのデプロイは**手動**です。`git push` では反映されません。

```bash
cd server
npx wrangler login       # ブラウザ認証が必要。未ログインならまずこれ
npx wrangler deploy
```

- `wrangler.jsonc` には `keep_vars: true` を設定してあり、ダッシュボードで設定した変数や Secrets は保持されます。ただし `vars` に書いた値はデプロイで上書きされます。ダッシュボードで値を変えたら、同じ値を `wrangler.jsonc` にも反映してからデプロイしてください(過去に `UNITS_PER_AD` で食い違いがあり、本番値の10に合わせてからデプロイしました)。
- wrangler v4 の KV 操作は既定でローカル環境を見ます。本番の値を読み書きするときは必ず `--remote` を付けてください(付け忘れると「値が無い」と誤判定します)。
- ステージング: `npx wrangler deploy --config wrangler.staging.jsonc`。
- 本番の Keepa API キーなどは Cloudflare の Secrets にだけあり、ローカルの `.env` にはありません。そのためローカルで Keepa 実データの検証はできません。

#### Secrets(名前のみ。値はリポジトリやチャットに書かない)

`npx wrangler secret put <NAME>` で登録します。秘密値をシェルの引数に書かず、標準入力から渡します。

| Secret | 用途 |
|---|---|
| `LWA_CLIENT_ID` / `LWA_CLIENT_SECRET` | Login with Amazon(SP-API の OAuth) |
| `SPAPI_APP_ID` | Seller Central のアプリ管理に表示される application_id |
| `OAUTH_STATE_SECRET` | OAuth state の HMAC 署名専用。未設定だと `/oauth/login` は 503 |
| `KEEPA_API_KEY` | 共有 Keepa キー |
| `ADMIN_TOKEN` | 無料枠リセット API 用。未設定だと 503、不一致は 403 |
| `APPLE_IAP_PRIVATE_KEY` / `APPLE_IAP_KEY_ID` / `APPLE_IAP_ISSUER_ID` | App Store Server API 用の App 内課金キー(App Store Connect API の鍵とは別物) |
| `GOOGLE_PLAY_SERVICE_ACCOUNT_EMAIL` / `GOOGLE_PLAY_SERVICE_ACCOUNT_KEY` | Google Play の購入検証用サービスアカウント(Android 版用。2026-12-23 に本番へ登録済み。未設定だと `platform: android` のセッション作成は 503) |
| `BILLING_TOKEN_KEYS` / `BILLING_TOKEN_KEY_ID` | 匿名セッション・利用資格の署名鍵(Apple や OAuth の鍵と共用しない) |
| `REVIEW_ACCESS_CODE` | Google Play の審査担当者に渡すコード(登録済み。未設定だと `/api/billing/code/redeem` は 400 `invalid_code`。詳細は `docs/BILLING-OPERATIONS.md`) |

`LWA_REFRESH_TOKEN` はどの環境にも置きません。利用者ごとの refresh token を端末から都度受け取る方式(BYO)です。公開値の `MARKETPLACE_ID`、`SPAPI_ENDPOINT`、`LWA_REDIRECT_URI` などは `wrangler.jsonc` の `vars` にあります。

## テスト

### サーバー

```bash
cd server && npm test        # node --test test/*.test.js。553件(2026-12-23 時点ですべて成功)
```

購入検証のうち Workers 上の Apple 署名検証は、テスト用 Worker で別途確認します(テスト用ルート証明書を使うため、この Worker は絶対にデプロイしない)。

```bash
cd server
npx wrangler dev --config test/worker/wrangler.json --local --port 8793
curl http://127.0.0.1:8793
```

### Android

```bash
cd android && source scripts/env.sh
./gradlew testDebugUnitTest          # JVM 単体テスト(JUnit 4、MockWebServer、kotlinx-coroutines-test)
./gradlew lintDebug                  # 静的検査
./gradlew connectedDebugAndroidTest  # Keystore の暗号化テスト。エミュレータ(または実機)が起動している必要がある
```

単体テストは 1065 件(2026-12-25 時点でそのコミットではすべて成功)。コミット前は `./gradlew testDebugUnitTest assembleDebug assembleRelease lint -q` で、リリースビルドも通します(lint の既知の指摘は、新しい版が出たことを知らせる種類だけ(`GradleDependency`・`AndroidGradlePluginVersion`・`NewerVersionAvailable`。件数は外の版の公開で変わる。依存の版は上げていない))。

アプリのアイコン(adaptive icon の前景 PNG と Play ストア用 512px)は、iOS のアイコン画像から次のコマンドで作り直せます(追加の導入は不要。背景のグラデーションの2色が標準出力に出るので、`res/drawable/ic_launcher_background.xml` の色と合わせます。最後の引数は確認用の見本の出力先で、リポジトリの外のフォルダを指定します): `xcrun swift android/scripts/make_icon.swift ios/BarcodeSedori/Assets.xcassets/AppIcon.appiconset/AppIcon1024.png android/app/src/main/res design/android <見本の出力先>`

`connectedDebugAndroidTest` は、エミュレータに入っているアプリの保存済みの秘密値(Amazon 連携のトークンなど)を消します(テストが本物の Keystore の鍵を作り直すため)。

### iOS

`ios/tests/` の Swift ファイルは、対象のソースだけを `swiftc` でコンパイルして実行する単体テストです(Xcode のテストターゲットは使っていません)。リポジトリのルートで実行します。

```bash
# 例1: 出品価格の自動入力フォールバック
swiftc -module-cache-path /tmp/sellerlens-swift-cache \
  ios/BarcodeSedori/Sources/Models/ListingModels.swift \
  ios/BarcodeSedori/Sources/Models/OffersModels.swift \
  ios/tests/ListingAutoFillFallbackTests.swift -o /tmp/lf && /tmp/lf

# 例2: 購入同期クライアント
swiftc -parse-as-library -module-cache-path /tmp/sellerlens-swift-cache \
  ios/BarcodeSedori/Sources/API/BillingClient.swift \
  ios/tests/BillingClientTests.swift -o /tmp/sellerlens-billing-client-tests
/tmp/sellerlens-billing-client-tests
```

テストは `AdaptiveBannerLayout`、`BatteryDeclaration`、`BillingClient`、`BrandAndReleaseDate`、`DangerousGoods`、`EntitlementRestore`、`GraphArchive`、`GraphFetchPolicy`、`HistoryChunkStorage`、`ListingAutoFillFallback`、`OcrCodeExtractor`、`OcrQuota`、`PriceSnapshot`、`ProductCodeNormalizer`、`ReviewPromptPolicy`、`SpApiAuthorizationCallback` の16本です。各ファイルの先頭コメントに実行コマンドがあるものと、上記のようにソースを自分で組み合わせるものがあります(`@main` を持つものは `-parse-as-library` が必要)。

## リリース手順

App Store Connect API の鍵と設定は、このリポジトリの外にあります(パスのみ記載)。

- 鍵: `~/.appstoreconnect/private_keys/AuthKey_<KeyID>.p8`
- 設定: `~/.config/appstore-connect/config.json`(`keyPath`、`keyId`、`issuerId`、`defaultAppId`)

`.p8` は Apple が再ダウンロードを許さないため、紛失すると鍵の再発行が必要です。`.gitignore` で `*.p8` を除外しています。App 内課金用の鍵(Worker の `APPLE_IAP_*`)は別物で、App Store Connect API には使えません。

### 1. バージョンとビルド番号を上げる

`ios/BarcodeSedori/project.yml` の `MARKETING_VERSION` と `CURRENT_PROJECT_VERSION` を更新し、`xcodegen generate` します。ビルド番号は App Store Connect 上で増え続ける必要があります。`Generated/Info.plist` はビルド設定を参照しているので、固定値を書かないでください(過去に固定値のせいでアップロードが拒否されました)。

### 2. アーカイブとアップロード

このMacは Xcode に Apple ID をログインしておらず証明書もないため、App Store Connect API の鍵で署名します。**必ず Release 構成**でアーカイブします。

```bash
CFG=~/.config/appstore-connect/config.json
KEY_PATH=$(node -p "JSON.parse(require('fs').readFileSync('$CFG','utf8')).keyPath.replace(/^~/, require('os').homedir())")
KEY_ID=$(node -p "JSON.parse(require('fs').readFileSync('$CFG','utf8')).keyId")
ISSUER=$(node -p "JSON.parse(require('fs').readFileSync('$CFG','utf8')).issuerId")

xcodebuild -project ios/BarcodeSedori/BarcodeSedori.xcodeproj -scheme BarcodeSedori \
  -configuration Release -destination 'generic/platform=iOS' \
  -archivePath /tmp/SellerLens.xcarchive -allowProvisioningUpdates \
  -authenticationKeyPath "$KEY_PATH" -authenticationKeyID "$KEY_ID" \
  -authenticationKeyIssuerID "$ISSUER" archive

xcodebuild -exportArchive -archivePath /tmp/SellerLens.xcarchive \
  -exportOptionsPlist /tmp/ExportOptions.plist -exportPath /tmp/SellerLens-export \
  -allowProvisioningUpdates -authenticationKeyPath "$KEY_PATH" \
  -authenticationKeyID "$KEY_ID" -authenticationKeyIssuerID "$ISSUER"
```

- `ExportOptions.plist` はリポジトリに置いていません。`method` を `app-store-connect`、`destination` を `upload` にし、`teamID` に `project.yml` の `DEVELOPMENT_TEAM` を入れて作ります。
- zsh は変数の単語分割をしないため、上記のように鍵情報は個別の変数に分けて渡します。
- GoogleMobileAds / UserMessagingPlatform の dSYM 不足の警告は出ますが、アップロード自体は成功します。
- アップロード後、`node tools/appstore-connect/status.mjs` などでビルドの `processingState` が `VALID` になるのを待ちます。TestFlight で実機確認します。
- 輸出コンプライアンス(暗号化の使用)は、`Info.plist` に `ITSAppUsesNonExemptEncryption` が無いため、ビルドごとに回答が必要です。build13 以降は App Store Connect API でビルドに `usesNonExemptEncryption=false` を設定しています(独自の暗号化は使っておらず、HTTPS のみ)。回答しないと TestFlight で `MISSING_EXPORT_COMPLIANCE` のまま配信されません。

### 3. 審査への提出

- メタデータ(説明、キーワード、スクリーンショット、審査メモ、「このバージョンの新機能」)を整え、ビルドを紐付けて提出します。
- **審査への提出は取り消しが効きにくい操作**なので、スクリプトで自動化せず、確認のうえ手動で行います。
- 却下後の再提出は、API 経由だと 409「not ready」になるため、App Store Connect の画面から行います。Resolution Center のメッセージ送受信と添付ファイルのアップロードも API に無く、Web 画面での操作が必須です。返信文の過去例は `appstore-review-reply/` にあります。

### Android(内部テストまで)

```bash
cd android && source scripts/env.sh && ./gradlew bundleRelease
```

成果物は `android/app/build/outputs/bundle/release/app-release.aab`(Google Play Console の内部テストへ上げる)。`local.properties` の項目(`admob.appId`・`posthog.apiKey`・`release.*` の4つ)が欠けていると、項目名を挙げて中止します。`keytool` は `source scripts/env.sh` したシェルで実行してください(しないと「Unable to locate a Java Runtime」と出ます)。**公開の順序は、サーバーの本番デプロイと `config-android` を、AAB の Play へのアップロードより先に行います**(古い本番は `platform` を見ずに iOS 用の広告設定を返すため。AAB を上げると Google の公開前レポートがアプリを本番につないで起動する)。詳しい手順は `docs/android-release-guide.md` を参照。

### `tools/appstore-connect/` の使い方

依存パッケージなしの Node スクリプトで、鍵のパスだけを扱い鍵の中身は出力しません。環境変数なしで動きます(一時的に別の鍵を使うときだけ `ASC_KEY_PATH` / `ASC_KEY_ID` / `ASC_ISSUER_ID` を指定)。キーのロールは App Manager 以上が必要です。

```bash
node tools/appstore-connect/status.mjs               # 審査状況、ビルド番号、却下理由まで表示
```

任意のエンドポイントを叩くときは、`asc.mjs` の CLI 実行に頼らず、`asc` を import するスクリプトを書いて実行します。**リポジトリのパスに日本語が含まれると `asc.mjs` を直接実行しても何も起きません**(`import.meta.url` の比較が一致しないため)。

```js
// /tmp/asc-run.mjs
import { asc } from '/絶対パス/tools/appstore-connect/asc.mjs';
const r = await asc('GET', '/v1/apps?limit=10');
console.log(JSON.stringify(r, null, 2));
```

できること: 審査状況・却下理由の取得、審査メモ・説明文・キーワードの更新、ビルドの差し替え、審査への提出。詳細は `tools/appstore-connect/README.md`。

## 運用

### 障害告知・お知らせ(アプリ更新なしで出せる)

```bash
cd server && npm run notice
```

対話式で「新しい告知を出す / 配信中の告知を止める」を選べます。確認画面で `yes` と正確に入力したときだけ本番 KV(`ADS_CONFIG` の `notice` キー)へ書き込みます。反映まで最大60秒かかります。リンク先は `https://sellira.jp/` 配下のみ受け付けます。一度閉じた利用者には同じ `id` の告知は再表示されません。サーバー自体が落ちている障害では出せません。

### 広告設定(AdMob)

広告枠の配信設定は KV の `ADS_CONFIG` / `config` キー(JSON: `version`、`slots`、`affiliates`)です。枠は `search_ad`、`products_bottom`、`purchase_bottom`、`settings_bottom`(バナー)と `rewarded_scan`(リワード)。アプリ側の AdMob アプリ ID は `project.yml` の `GADApplicationIdentifier` で、こちらはアプリ更新が必要です。KV の切り替えはアプリ更新が不要で、`version` を1つ上げて書き込みます。

```bash
cd server
npx wrangler kv key get "config" --binding ADS_CONFIG --remote --text   # 現在値
npx wrangler kv key put "config" --binding ADS_CONFIG --remote --path <編集したファイル>
```

Android 版向けの設定は別キー `config-android`(形式は `config` と同じ)で、アプリは `GET /api/ads?platform=android` で取得します。`config-android` が無い・JSON が壊れているときは空の設定(`{"version":0,"slots":{},"affiliates":{}}`)を返し、iOS 用の `config` へはフォールバックしません(iOS の広告ユニット ID を Android に配らないため)。`platform` が無い、または `android` 以外なら従来どおり `config` を返します。iOS 用と Android 用は別々に60秒キャッシュします。`config-android` キーは 2026-12-24 に本番の KV に作成済みです(AdMob の5枠と楽天)。

本番の広告ユニットを自分でタップしないでください(無効トラフィックとして AdMob アカウント停止のリスクがあります)。`https://sellira.jp/app-ads.txt` は LP リポジトリ側で配信しています。

### 無料枠の調整とリセット

- 調整: KV の `quota-limits` キーに `{"baseDailyUnits":5,"unitsPerAd":10,"maxDailyUnits":100}` の形で書く(`--remote` 必須)。不正な JSON や範囲外の値は無視して環境変数の値に戻ります。
- 端末単位のリセット: DEBUG ビルドの 設定 → 開発者向け →「無料枠クォータをリセット」(`POST /api/admin/quota-reset`、`ADMIN_TOKEN` が必要)。リセットは、そのときの接続先(既定は本番)に送られます。接続先を変えていなければ本番の枠が戻ります。

### 課金まわり

購入検証の設定・鍵更新・通知漏れの復旧・ロールバック時の注意は `docs/BILLING-OPERATIONS.md` にまとまっています。署名鍵を更新するときは `BILLING_TOKEN_KEYS` に新旧両方を入れてから `BILLING_TOKEN_KEY_ID` を新鍵へ切り替えます。旧サーバーコードへ戻すと自己申告 Pro の脆弱性が再開するため、通常の障害フォールバックとしては戻しません。

### Keepaトークン残量のSlack通知

共有Keepaキーの残量が `KEEPA_ALERT_THRESHOLD`(既定60、`wrangler.jsonc`)を下回ると、Slack の Incoming Webhook へ1時間に1回まで通知します(復旧通知はなし)。Webhook URL は secret で登録します。未設定なら通知しません。

```bash
cd server && npx wrangler secret put SLACK_WEBHOOK_URL
```

### 別リポジトリ

LP(sellira.jp、プライバシーポリシー、お知らせページ、お問い合わせ、`app-ads.txt`)は `sellira-site`(`~/Claude/Projects/sellira-site`)で管理し、push で Cloudflare Pages に自動デプロイされます。このリポジトリの GitHub は `yuriasu2/-barcode_sedori` です。

## 主要ドキュメント一覧

最新の状況を知りたいときは `SESSION-HANDOFF.md` の先頭から読みます。ただし先頭の「現在の状態」は 2026-10-03 時点で、それ以降の変更は下の「実装履歴」と `git log` で補ってください。

| ファイル | 内容 | 現在の信頼度 |
|---|---|---|
| `SESSION-HANDOFF.md` | セッション間の引き継ぎ書。新しい順の作業記録と運用ノウハウ(AdMob 切替、Keepa キャッシュ、再インストールで連携が壊れた件など) | 先頭は2026-10-03時点。下の古い節は当時の前提 |
| `APP-FEATURES.md` | 機能紹介(営業・説明用) | 概ね有効 |
| `DESIGN.md` | 初期の設計書(ローカル PC サーバー前提) | 古い。インストアコード対応や Node 構成は廃止済み |
| `FREEMIUM-PLAN.md` | フリーミアム化の企画書。StoreKit・AdMob・公開後の課題 | 冒頭にある通り、プラン別制限の数値は廃止済み |
| `docs/superpowers/specs/2026-07-31-freemium-v2-limits-design.md` | 現行の無料枠ユニット設計(クールダウン等の数値は実装と差異あり) | 概念は有効 |
| `REVIEW-PROMPT.md` | レビュー依頼の表示条件 | コードと一致 |
| `APP-STORE-SERVER-VERIFICATION-PLAN.md` | Pro 購入のサーバー検証の企画と実装状況 | 冒頭の「現在の状態」が最新 |
| `docs/BILLING-OPERATIONS.md` | 購入検証の運用手順、Secrets、鍵更新、復旧 | 有効 |
| `docs/android-release-guide.md` | Android 版を Google Play の内部テスト → 実機確認 → 本番申請まで進める依頼者向けの手順書(順序、ビルドの準備、実機確認の表、データ セーフティの材料、審査員向けの説明の下書き、決めること) | 2026-12-11 作成。Google 側の事実は確認済み・未確認を区別して記載 |
| `KEEPA-TOKEN-PLAN.md` | Keepa トークン枯渇対応の旧企画 | 旧版。新版は `docs/superpowers/specs/2026-08-02-keepa-token-depletion-design.md` |
| `CLOUDFLARE-MIGRATION-PLAN.md` | Render から Cloudflare Workers への移行計画 | 移行済みの記録 |
| `tools/appstore-connect/README.md` | App Store Connect API クライアントの使い方 | 有効 |
| `APPSTORE-CONNECT-DRAFT.md` | App Store Connect への申請文言案 | 履歴 |
| `APPSTORE-LISTING-DRAFT.md` | Amazon 販売パートナーアプリストア掲載フォームの記入案 | 古い記述あり |
| `SPAPI-APPSTORE-CHECKLIST.md` | SP-API アプリを公開・掲載するためのチェックリスト | 参考 |
| `PRIVACY-POLICY-DRAFT.md` | プライバシーポリシーの草案(公開版は LP 側) | 草案。公開版が正 |
| `appstore-review-reply/` | 審査への返信文・審査メモ | 履歴 |
| `DEPLOY.md`、`render.yaml` | 旧 Render 構成のデプロイ手順 | 古い。現在は Workers |
| `server/README.md` | 旧サーバー(Node)の README | 古い |
| `CHANGES-v2.md` 〜 `CHANGES-v6.1.md` | 2026-07 初期の改修仕様 | 履歴 |
| `docs/superpowers/specs/`、`plans/` | 機能ごとの設計書と実装計画 | 履歴として参照 |
| `CLAUDE.md` | Claude Code 向けの作業ルール(役割分担、README 更新、push 方針) | 有効 |

## 実装履歴

新しいものを上に追記します(日付、1〜2行)。

- 2027-01-03: 仕入れ内容の粗利益を、仕入れ価格が未入力のときは0円として計算して表示するようにした(iOS。以前は「—」)。
- 2027-01-03: iOSで出品済みの商品をもう一度仕入れリストに追加できるようにし、実額を取れないときの概算にもFBA手数料を足して(不明なら注意を表示)、危険物・電池の欄をプランに関係なく連携中に出すようにした。サーバーの `GET /api/listings/dangerous-goods` もPro条件を外して連携トークンだけ必須にした。サーバーは本番反映済み(Version `3002c084`、戻す場合の直前の版は `c95c1b48`)、iOS 1.0.6 (41) を TestFlight にアップロード。
- 2027-01-03: 設定の検索に「粗利からFBA手数料も引く」(既定オフ)を追加し、価格カードの粗利を出品の「FBAを利用」から切り離した(iOS)。未連携でも Keepa の FBA 手数料で概算する。1.0.6 (41) から。
- 2027-01-02: 一括出品で、危険物・電池が未回答の FBA 商品は Amazon の商品情報を確かめ、問題なさそうなものだけ出品するようにした(iOS。それ以外は止めて、仕入れ内容での確認を案内)。iOS 1.0.6 (40) を TestFlight にアップロード。
- 2027-01-02: 仕入れリストの追加・編集と出品設定を無料プランに開放し、出品・一括出品はPro限定のままにした(iOS)。手数料の実額は Amazon 連携だけで取得できるようにした(サーバー)。サーバーは本番反映済み(Version `c95c1b48`、戻す場合の直前の版は `7cbab2e4`)、iOS は 1.0.6 (40) から。
- 2027-01-01: 価格カードを最大4行の表示にし、4行に収まらないときは右側のスクロールバーを常に表示するようにした(iOS。検索結果・商品詳細・仕入れ内容)。1.0.6 (40) から。
- 2027-01-01: 価格カードの見出しに粗利を表示し、行を押すとその価格の粗利に切り替わるようにした(iOS。商品詳細は商品カードの画像・タイトルから開く)。サーバーは価格ごとの手数料表 `feeTable` を返し、利益アラートの手数料に消費税を含め、出品者数を新品・中古別の正しい人数に修正(以前は一覧の20件で頭打ち、利益アラートは全コンディションの合計)。サーバーは本番反映済み(Version `7cbab2e4`、戻す場合の直前の版は `7995ad2c`)、iOS 1.0.6 (39) を TestFlight にアップロード。
- 2027-01-01: 手数料の計算を修正(iOS・サーバー)。FBA 手数料に消費税を二重に足さない、概算の成約料を80円→140円(PCソフトも対象に追加)、料率不明時を15%→15.4%、「PerItemFee」を「基本成約料」と表示し0円なら出さない。サーバーは本番反映済み(Version `7995ad2c`、戻す場合の直前の版は `02389067`)。iOS の概算の修正は 1.0.6 (39) から。
- 2027-01-01: 電池・危険物の案内文の「Amazonの登録」を「Amazonの商品情報」に統一(iOS・サーバー)し、仕入れリストの出品と CSV のアイコンを変更(iOS)。検索タブの入力欄に全消去の ✗ を追加し、日本語キーボードの数字モード(テンキー)で開くようにした(iOS)。仕入れリストの選択中のアイコンの下に「削除・状態・CSV・出品」の文字を付けた(iOS)。サーバーは本番反映済み(Version `02389067`)、iOS 1.0.6 (38) を TestFlight にアップロード。
- 2027-01-01: 危険物の登録が「不明」の商品に対応したサーバーを本番デプロイ(Worker Version `fc7d1e0c`、戻す場合の直前の版は `f43c616a`)し、iOS 1.0.6 (37) を TestFlight へアップロード(実機と実際の出品は未確認)。
- 2027-01-01: Amazon の危険物の登録が「不明」の商品を、利用者が該当するかを選んで出品できるようにした(iOS・サーバー。Android 未対応)。設計は `docs/superpowers/specs/2027-01-01-hazmat-unknown-design.md`。
- 2027-01-01: iOS 1.0.6 (36) を TestFlight へアップロード(ピンチズームと、電池の注意書きの変更を含む。サーバーの変更なし。実機は未確認)。
- 2027-01-01: iOS のスキャン画面で、2本指のピンチによる拡大・縮小に対応(望遠がある機種は遠くで望遠レンズを使う)。読み取っても倍率は戻さない。単体テストとシミュレーター向けビルドのみ確認し、実機は未確認。
- 2026-12-31: 仕入れ内容の電池の注意書きを変更(iOS)。リチウム電池はアプリで登録値を直せないため、「直してください」をやめてセラーセントラルを案内する。
- 2026-12-31: リチウム電池の足りない項目の入力に対応したサーバーを本番デプロイ(Worker Version `f43c616a`、戻す場合の直前の版は `d734b3d7`)し、iOS 1.0.6 (35) を TestFlight へアップロード(実機と実際の出品は未確認)。
- 2026-12-31: リチウムイオン系の商品で、カタログに無い電池の数・セルの数・電力量(Wh / mAh)を仕入れ内容で入力して FBA 出品できるようにした(iOS・サーバー)。電池の詳細に mAh を表示し、材質の日本語名を追加。Amazon の検査モードでは有効。Android 未対応。設計は `docs/superpowers/specs/2026-12-31-battery-missing-fields-input-design.md`。
- 2026-12-31: 電池入り商品の FBA 出品に対応したサーバーを本番デプロイ(Worker Version `d734b3d7`、戻す場合の直前の版は `e1ca48fe`)し、iOS 1.0.6 (34) を TestFlight へアップロード(実機と実際の出品は未確認)。
- 2026-12-31: 電池入り商品の FBA 出品に対応(iOS・サーバー)。カタログから電池の有無と材質を自動で入れ、リチウムは重量・電力量などもカタログの値を送る。仕入れ内容の「危険物・電池」は1行の要約にし、タップで開く。Amazon の検査モードでは有効、実際の出品は未確認。Android 未対応。設計は `docs/superpowers/specs/2026-12-31-fba-battery-listing-design.md`。
- 2026-12-31: iOS 1.0.6 (33) を TestFlight へアップロード(仕入れ内容を開いたときの価格の自動取得、ブランドと発売日、カートの印 `㋕`、仕入れ内容の行間。実機は未確認)。
- 2026-12-31: `/api/search` に `brand` を追加したサーバーを本番デプロイ(Worker Version `d442f454`、戻す場合の直前の版は `df47fb9e`)。
- 2026-12-31: 商品詳細と仕入れ内容にブランドと発売日を追加し「参考価格」を「定価」に改名、価格カードにカートの印 `㋕`、仕入れ内容の行の高さを44に(iOS。ブランドはサーバーの `brand` を使う。Android 未対応、App Store 未提出)。
- 2026-12-31: iOS で仕入れ内容を開いたとき最新の価格を自動取得するようにした(設定でオフ可、既定オン、Amazon 連携中のみ)。Android は未対応、App Store は未提出。
- 2026-12-31: iOS 1.0.6 (32) を TestFlight へアップロード(同じコンディション優先の自動入力、商品詳細と仕入れ内容の新レイアウト、履歴の JAN の表示を追加。実機は未確認)。
- 2026-12-31: iOS の履歴の一覧で、画面表示の「拡大」などで横幅が足りないと JAN が途中で切れる不具合を修正(行全体を均等に縮める)。
- 2026-12-31: iOS の商品詳細と仕入れ内容を、検索タブと同じ余白・箱なしのレイアウトに変更。見出し部分は「JAN・ランク」と「参考価格・検索日(仕入れ日)」を縦線で区切った2列だけにし(画面表示の「拡大」でも2列に収まるよう余白と文字を詰める)、出品制限は検索タブと同じ警告マークで表示(商品詳細でも確認するようにした)。仕入れ内容にも新品・中古の価格カードを追加。Android は未対応、App Store は未提出。
- 2026-12-31: iOS の出品価格の自動入力を、同じコンディションの最安値優先に変更(設定で新品/中古の区分だけの判断に戻せる)。Android は未対応、App Store は未提出。
- 2026-12-30: Android の versionCode 5(1.0.0)を Play Console の内部テストで公開(テスター1人、未審査)。エラーは無し、警告は1件(ネイティブコードのデバッグ シンボル)。実機での確認はまだ。
- 2026-12-30: iOS 1.0.5 (31) を App Store の審査へ提出(承認後に自動公開)。内容はグラフの1週間表示、古いグラフと再取得の不具合の修正、グラフ取得の待ち時間の変更、タブの後ろの余白の修正。
- 2026-12-30: Android の番号を versionCode 5(1.0.0)に上げた。中身はグラフ取得の待ち時間の変更(前のスキャンから7秒未満のときだけ7秒待つ)。内部テストへの公開はまだ。
- 2026-12-30: Android: Amazon 連携済みで共有の Keepa 枠を使う人のグラフ取得を iOS と同じ規則に変更。5秒待ちをやめ、前のスキャンから7秒未満のときだけ7秒待ち、それ以外と「タップして再読み込み」は即時取得(内部テスト公開中の versionCode 4 には未反映)。
- 2026-12-30: iOS 1.0.5 (31) を TestFlight へアップロード(グラフ取得の待ち時間の変更を追加。実機は未確認)。
- 2026-12-30: iOS: Amazon 連携済みで自前の Keepa キーを使わない人のグラフ取得は、前のスキャンから7秒未満のときだけ7秒待ち、それ以外と「タップして再読み込み」は即時取得に変更(Android は未対応で5秒待ちのまま)。
- 2026-12-30: グラフが「一時的に取得できません」のまま再取得できない不具合を修正(通信を切ったリクエストの残骸を取り直し、切れても取得とキャッシュ保存は続ける。Keepa 呼び出しは25秒で打ち切り)。本番の Worker へデプロイ(Version `df47fb9e-1804-4e2a-a5b1-b882dbd815eb`、前は `5942334e-c7bf-4f9d-964c-2f92b8a780f7`)し、取得を途中で取り消した商品を取り直せることを本番で確認。
- 2026-12-29: iOS 1.0.5 (30) を TestFlight へアップロード(グラフの1週間表示と、24時間以上たった保存グラフの取り直しを追加)。
- 2026-12-29: Android の versionCode 4(1.0.0)を Play Console の内部テストで公開(テスター1人、未審査)。エラーは無し、警告は1件(ネイティブコードのデバッグ シンボル)。実機での確認はまだ。
- 2026-12-29: Android の番号を versionCode 4(1.0.0)に上げた。中身はグラフの「1週間」と24時間での取り直し、リンクボタンの折り返しとカメラの許可の案内の文字切れの修正。内部テストへの公開はまだ。
- 2026-12-29: iOS版・Android版のグラフに「1週間」を追加。あわせて、端末に保存したグラフが検索でも期限なしに使われ古いまま表示される不具合を直した(受け取りから24時間で取り直す。Keepa トークンの節約のためサーバー側は6時間のまま)。iOS 1.0.5(29)・Android versionCode 3 には未反映。
- 2026-12-29: Android版で、文字を大きくした狭い端末だとカメラの許可の案内の「設定を開く」が切れるのを直した(案内が収まる高さまでカメラ部分を伸ばす)。versionCode 3 には未反映。
- 2026-12-29: Android版の検索結果で、横幅の狭い実機だとリンクボタンが下の段へ回るのを直した(ボタンの幅を縮めて情報の右に収める。エミュレータの 320・360・411dp で確認)。versionCode 3 には未反映。
- 2026-12-29: Android の versionCode 3(1.0.0)を Play Console の内部テストで公開(テスター1人、未審査)。実機での確認はまだ。
- 2026-12-29: Android の番号を versionCode 3(1.0.0)に上げた。中身は無料 OCR の制限の変更、見た目の調整、下端に付けた下部タブ。AAB の作成と内部テストへのアップロードはまだ。
- 2026-12-29: Android版の下部タブを、iOS のような浮いた形から、画面の下端に隙間なく付けた幅いっぱいのバーに変えた。
- 2026-12-29: iOS 1.0.5 (29) を TestFlight へアップロード(「透明度を下げる」がオンのときのタブの後ろの余白の修正。実機は未確認)。1.0.4 (28) は審査を通り、App Store で公開済み。
- 2026-12-29: iOS版で、「透明度を下げる」がオンのときにタブの後ろへ不透明な帯(余白)が出るのを直した(iOS 26 以降。普段の表示は変更なし。App Store には未提出)。
- 2026-12-29: Android版で、スクロールしたときの見出しの帯と線、設定の一覧の末尾の余白、説明文の次の見出しの間隔を iOS 版に合わせた。
- 2026-12-29: Android版と iOS 版を全画面で見比べ、残っていた差(履歴の行の間隔、ダークの区切り線の色、選択中の行の線、設定の脚注の余白、グラフの凡例の折り返しなど)を直した。
- 2026-12-29: Android版の仕入れフォームの見た目を iOS 版に合わせた(追加は下からのシート、一覧からの編集は横に進む画面)。これで全画面が iOS 風の部品に置き換わった。
- 2026-12-29: Android版の履歴・商品詳細・仕入れタブの見た目を iOS 版に合わせた(左払いの削除、中央のカード型の確認、選択中の操作の並び、順位と価格の桁区切りを含む)。
- 2026-12-29: Android 版の見た目の残りの差を iOS に合わせた(題なしの警告、ダイアログ中の下部タブの灰色と影、チェックの印、グラフの「万」のすき間、説明文の折り返し、お知らせ・Pro 案内の寸法)。
- 2026-12-29: Android版の設定(下位画面を含む)・Amazon/Keepa 連携・Pro 案内の見た目を iOS 版に合わせた。設定の「Amazon連携」は横に進む画面に、SKU 部品の並べ替えは「編集」中の取っ手に、部品・仕入先・送料の削除は左払いに変更。
- 2026-12-29: Android 版の和欧間のすき間を字間ではなく小さい空白で作るように直し(Android 15 以降で位置が半分ずれていた)、鎖・カメラ・歯車・警告・仕入れカートなどのアイコンを iOS の形に合わせた。
- 2026-12-29: Android版の検索タブ(検索欄・カメラ上の切り替え・結果カード・出品者パネル・グラフ・お知らせ・枠切れの案内)の余白・文字・色を iOS 版に合わせた。
- 2026-12-29: Android版の日本語の字幅・和欧間のすき間・太さを iOS に合わせた(`ui/ios/IosJapanese.kt` の `iosAnnotated`。`IosText` と入力欄に適用)。
- 2026-12-29: Android版の見た目を iOS 版に寄せる第1段階。書体(Inter)・色・共通部品(`ui/ios/`)・浮いた下部タブ・ダイアログを差し替え(各画面の置き換えはこれから)。
- 2026-12-29: Android の無料 OCR も iOS と同じ「1日1回・商品が見つかったときだけ消費」に変え、上限のダイアログの文をそろえた(サーバー変更なし。Google Play へは未アップロード)。
- 2026-12-29: Play Console の「ログインの詳細」に、基本機能と Amazon 連携の手順を保存した(審査へは未送信)。Pro の手順は、持ち主が審査用コードを入れて保存する。
- 2026-12-29: Google のサポートから返事。「ログインの詳細」は、審査用コードの手順と、Amazon 連携の認証情報を渡せない理由の説明で申告できる(通るかは審査で決まる)。申告に入れる英文を `docs/play-console-answers.md` に仕上げた。
- 2026-12-28: iOS 1.0.4 (28) を App Store の審査へ提出(承認後に自動公開)。審査メモの先頭に、カメラの設定が機種によって表示されないことの説明を追加した。
- 2026-12-28: iOS の OCR の無料枠を使い切ったときのポップアップを「OCRは1日1回までです。無制限でスキャンするにはProプランにアップグレードしてください。」に変更した(build 28)。
- 2026-12-28: build 27 のカメラの動作は、持ち主が実機(iPhone 17 Pro Max・17e)で確認して了承。
- 2026-12-28: iOS の「カメラの自動切り替え」がオフ(既定)のときを、対応機種では広角固定から超広角固定+2倍拡大に変更した(非対応機種は広角固定のまま)。build 27、実機は未確認。
- 2026-12-28: iOS の設定「検索」に「カメラの自動切り替え」を追加した(既定はオフで、オフのときは 1.0.3 と同じ広角固定・等倍。オートフォーカスできる超広角がある機種にだけ表示)。build 26、実機は未確認。
- 2026-12-28: build 25(超広角と広角の自動切り替え)は、持ち主が iPhone 17 Pro Max の実機で、近距離と30cmの両方のバーコードを読めることを確認。
- 2026-12-28: build 24(超広角固定+2倍)は iPhone 17 Pro Max の実機で、近くは読めるが30cmほど離すと読めなかったため、build 25 で超広角と広角の自動切り替えに変更。build 25 は実機未確認。
- 2026-12-28: iOS 1.0.4(build 24)のスキャンを、オートフォーカスできる超広角がある機種では超広角固定+2倍拡大に変更(iPhone 17 Pro Max の広角が近いバーコードに合焦しないため)。TestFlight にアップロード済み(OCR の1日1回化も初めて入る)。実機は未確認。
- 2026-12-28: iOS の開発用ビルドで、本物の審査用コードで Pro になり、出品制限が表示されることを、持ち主が実機(iPhone 17e)で確認。
- 2026-12-28: iOSの開発用ビルド(Debug)限定で、設定の「開発者向け」に審査用コードの入力欄を追加した(サーバー側もProになり、出品制限の確認・出品を試せる)。App Store版(Release)には画面・通信・文字列とも含まれない。
- 2026-12-27: Google Play の「ログインの詳細」の申告方法(審査用コードと Amazon 連携の機能の扱い)を、Play Console から Google のサポートへ問い合わせた(返事待ち)。対象年齢とデータ セーフティの提出は、この申告のあとでないと進められない。
- 2026-12-27: Android の実機で、入れ直した直後に購入の Pro が戻り、広告が出ないことを確認。手順書3章の必須の実機確認はこれで一通り完了(本物の広告でのリワードと、実機でのバックアップ復元は未確認)。
- 2026-12-27: Android の実機(スマホのバックアップはオフ)でアプリを入れ直すと、審査用コードの Pro・履歴・Amazon 連携が消えて初期状態に戻ることを確認(想定どおり)。バックアップからの復元は、エミュレータでだけ確認済み。
- 2026-12-27: Android の実機(versionCode 2、無料の状態)で、テスト広告のリワード動画を見たあとにスキャンの無料枠が回復することを持ち主が確認。
- 2026-12-27: Android の versionCode 2 を持ち主が実機で上書き更新し、履歴から追加した商品の出品価格の自動入力、Pro の状態とデータの引き継ぎ、更新後のスキャンに問題がないことを確認。
- 2026-12-27: Android の versionCode 2(1.0.0)を Play Console の内部テストで公開(テスター1人、未審査)。中身は履歴から追加した商品の出品価格の自動入力。実機での確認はまだ。
- 2026-12-27: Android の実機(内部テスト版 versionCode 1)で、同じ SKU の再出品と FBA の出品に問題がないことを持ち主が確認。出品まわりの必須の確認はこれで完了。
- 2026-12-27: Android(内部テスト版)の計測が本番の PostHog に届いていることを確認。同日のスキャンと Amazon 接続テストの一時的な失敗は、つなぎ直す前に検索が回復しており、連携切れではないと推測(失敗の種類は計測から分からない)。
- 2026-12-27: Android の実機(内部テスト版 versionCode 1)で、Amazon 連携・接続テスト・出品者ごとの価格一覧・1件の出品が正常に動くことを持ち主が確認。テスト購入の注文8件は Play Console ですべて「処理済み」、払い戻しなし。
- 2026-12-25: Android で、履歴から追加した商品にも仕入れフォームの出品価格が自動で入るようにした(価格が未保存・未出品の項目の編集も同じ)。versionCode 2。内部テストへは未アップロード。iOS は同じ動きのままで未対応。
- 2026-12-25: Android の実機(内部テスト版)で、バーコードのスキャンと本番の検索が問題なく動くことを持ち主が確認(Pro の状態)。
- 2026-12-25: 本物の審査用コードで Pro になり、広告と余白が消えることを、持ち主が Android の実機(内部テスト版)で確認。
- 2026-12-25: Android の実機で、テスト購入の期限切れ後に無料へ戻ることを持ち主が確認。無料に戻ったあと広告は出たり出なかったりする(枠は正常に置かれている。AdMob がストア未登録のため「要審査・配信を制限」で、これが原因と推測。アプリの修正なし)。
- 2026-12-25: iOS の無料 OCR を「1日5回・読み取り時に消費」から「1日1回・商品が見つかったときだけ消費」に変更(次のビルドから反映、サーバー変更なし。Android は未対応)。
- 2026-12-25: Android の実機(内部テスト版 1.0.0)で、テスト購入 → Pro の付与 → 広告の非表示 → 更新後の継続 → 入れ直し後の自動復元を持ち主が確認。期限切れで無料に戻るかは確認待ち。
- 2026-12-24: 内部テストのリスト(1人)をライセンステスターに指定し、定期購入の基本プラン `monthly` と特典 `free-trial-7d` を**有効化**。実際の購入はまだ試していない。
- 2026-12-24: Play Console に定期購入 `jp.sellira.sellerlens.pro.monthly`(基本プラン `monthly`: ¥1,980/月・日本だけ、特典 `free-trial-7d`: 7日間無料)を作成。どちらも**未公開**(有効化はまだ)。
- 2026-12-24: Play Console の内部テストで 1.0.0(versionCode 1)を公開(テスター1人、未審査)。一般には公開していない。端末へのインストール・定期購入の商品・ライセンス テスターはまだ。
- 2026-12-24: アップロード鍵で署名した AAB(1.0.0、versionCode 1)を作り、Play Console の内部テストに未公開のリリースとして保存。エラーは無し、警告は2件(テスター未指定、ネイティブ部品のデバッグ シンボル無し)。内部テストの公開と実機での確認はまだ。
- 2026-12-24: Android 用の広告設定(KV の `config-android`)を本番に書き込み。`?platform=android` に5枠と楽天が返り、iOS 用の `config` と応答は書き込み前と同じ。アプリでの広告の表示はまだ確かめていない。
- 2026-12-24: 審査用コード `REVIEW_ACCESS_CODE` を持ち主が本番の Worker に登録。仮のコードは 400 `invalid_code` で拒否され、iOS の応答は登録前と同じ。本物のコードで Pro になるかは、内部テスト版での確認がまだ。
- 2026-12-23: Google Play の購入確認用の Secrets 2つを本番の Worker に登録。Android の形のセッション作成が 503 から 200 になり、でたらめな購入番号に 400 `purchase_not_found`(Google が鍵を受け入れた)を確認。iOS の応答は登録前と同じ。実際の購入での確認はまだ。
- 2026-12-23: Android の購入確認用に、Google Cloud のプロジェクト `SellerLens` とサービスアカウントを作り、Google Play Android Developer API を有効化。Play Console に招待し、セラーレンズだけに購入の確認と承認の権限を付与。鍵の作成・Secrets の登録はまだ(`docs/android-release-guide.md` の行9)。
- 2026-12-23: 審査用コードに対応したサーバー(`416fc55`)を本番の Worker `barcode-sedori-api` へデプロイ(Version `8e463112-bbe6-4b02-a5f6-961773006760`、前は `fdecc9d1-4def-42cd-a106-ae630a6071f2`)。iOS の課金・広告・告知の応答と、変数・Secrets・接続先は反映前と同じ。`REVIEW_ACCESS_CODE` と Google Play の Secrets 2つは未登録で、コードはまだ使えない。
- 2026-12-23: Android の設定に審査用コードの入力欄を追加し、偽サーバーを対応させてエミュレータで通しで確認。サーバーは**未デプロイ**、`REVIEW_ACCESS_CODE` は**未登録**で、本番ではまだ使えない。
- 2026-12-23: サーバーに審査用コードの API(`POST /api/billing/code/redeem`)を追加し、コードの交換・削除後は更新できないようにした。**未デプロイ**・`REVIEW_ACCESS_CODE` 未登録。Android の画面は未実装。
- 2026-12-23: Google Play の審査担当者に Pro を見せる方法を、アプリ内の審査用コードに決定し、設計書を作成(`docs/superpowers/specs/2026-12-23-review-access-code-design.md`。実装は未着手)。Amazon 連携の3機能は、このコードでは見せられない。
- 2026-12-23: Play Console の広告 ID・データ セーフティ・ストアの文章を入力して保存(審査へは未送信)。レーティングは持ち主が回答し3歳以上。「ログインの詳細」は、審査担当者が有料を含む全機能を使える手段がアプリに無いため未入力(`docs/play-console-answers.md` の5章)。
- 2026-12-23: 問い合わせ用の `support@sellira.jp` を作成(Cloudflare Email Routing で運営者の Gmail へ転送。受信だけで、このアドレスからの返信はできない)。テストメールの到着を確認し、Play Console の連絡先に登録(カテゴリは「ビジネス」)。
- 2026-12-23: Google Play Console に Android 版のアプリを作成(`jp.sellira.sellerlens`、無料。まだ公開・配布はしていない)。
- 2026-12-23: Android 版の楽天市場ボタンを、iPhone 版と同じくアフィリエイトのリンクに対応(広告設定に ID があるときだけ。無ければ従来の検索ページ)。
- 2026-12-23: Google Play のアプリ名を iPhone 版と同じ「せどり・仕入れリサーチ - セラーレンズ」に決定(AdMob も同じ名前に変更)。
- 2026-12-23: AdMob に Android アプリと広告ユニット5つ(バナー4・リワード1、SSV 設定済み)を作成。KV の `config-android` はまだ書いていない。
- 2026-12-23: Play Console の申告の回答案(データ セーフティ、対象年齢など)、テスターの募集文、審査員向けの英文、Amazon への確認文を `docs/play-console-answers.md` に作成。
- 2026-12-23: Google Play の掲載情報の素材(説明文・横長の紹介画像・スマートフォン用の画像5枚)を `design/playstore/` に作成。商品はすべて架空で、画面はエミュレータと偽サーバーの見本データ(`/debug/samples`)で撮影。
- 2026-12-23: sellira.jp のプライバシーポリシー(日英)に、セラーレンズの Android 版の取得情報と、Pro の購入情報(iPhone と共通)の説明を追加して公開。
- 2026-12-20: Android 版も FBA 出品の危険物・電池の申告に対応(iOS の 018585b と同じ)。FBA のとき仕入れフォームに「危険物・電池(FBA)」を出し、カタログ上の電池・危険物ありは既定を「あり」にして注意を表示、「あり」のときは一括出品でサーバーを呼ばず失敗にしてセラーセントラルを案内(サーバーの 422 も同じ案内)。電池の選択肢は「なし/あり」とし、補足は項目名に書いた。
- 2026-12-20: Android 版も、仕入れフォームで中古の出品・価格が無いとき新品の最安値を出品価格に自動入力するよう変更(iOS の 92486e8 と同じ)。
- 2026-12-20: Android 版も8桁の JAN(EAN-8)のバーコードと、手入力の8桁・12桁(UPC)に対応(iOS の 03032c4 と同じ。00000付き/0付きの13桁に直して検索。OCR は対象外)。
- 2026-12-20: Android 版も OCR で4始まり以外の JAN(海外メーカーの国番号)を読むよう対応(iOS の 2ac5ff8 と同じ規則。2始まり・191/192・978/979 は JAN として拾わない)。
- 2026-12-19: iOS 1.0.3(build 23)が審査で承認され、App Store で公開(READY_FOR_SALE)。FBAの危険物・電池の申告、価格の自動入力と手数料の目安の改善、中古が無いときの新品最安値の自動入力、8桁JAN・海外の国番号のJAN(OCR)の読み取りを含む。
- 2026-12-19: 仕入れフォームで中古の出品・価格が無いとき、新品の最安値を出品価格に自動入力するよう変更(アプリは次のビルドから)。
- 2026-12-18: 8桁のJAN(EAN-8)に対応。バーコード読み取りと手入力で8桁を00000付きの13桁に直して検索、手入力の12桁UPCも先頭0付きで検索。サーバーも8桁・12桁を受け付ける(OCRは対象外、サーバーは同日本番デプロイ済み(Version fdecc9d1)・アプリは次のビルドから)。
- 2026-12-18: OCRで4始まり以外のJAN(海外メーカーの国番号、例: ティファール 312…)も読めるよう修正。2始まり・本の2段目(191/192)は除外(次のビルドから)。判定ロジックは `OcrCodeExtractor.swift` に切り出し、`tests/OcrCodeExtractorTests.swift` を追加。
- 2026-12-18 FBA出品の危険物・電池の申告に対応したサーバーを本番デプロイ(Worker Version `e110cc8b`、main `018585b`)。アプリ側は次のビルドから。
- 2026-12-18 FBA出品で危険物規制・電池の申告を送るよう対応(Amazonの「危険物規制」「電池本体、電池が必要な商品」必須エラーの解消)。既定は「該当しない・電池なし」で、カタログ上で電池・危険物ありの商品は既定を「あり」にしてアプリからのFBA出品を止め、Seller Centralを案内する(`GET /api/listings/dangerous-goods`、`POST /api/listings` の `dangerousGoods`、ありは422 `dangerous_goods_unsupported`。アプリが「なし」で送ってもサーバー側でカタログを確認し、電池・危険物ありなら同じく422。取得失敗時は止めない)。サーバー未デプロイ・iOSは次のビルドから。Android は 2026-12-20 に対応。
- 2026-12-11 サーバーの `main`(`d9e4c89` と同じ `server/`)を本番の Worker `barcode-sedori-api`(`api.sellira.jp`)へデプロイ(Version `0c352d95-cd21-41f8-b14c-7619457161ab`、前は `a2f47f16-f55b-4f9d-a195-42bcd0559c69`)。Android 向けのサーバー変更(Google Play の購入検証・プラットフォーム別の広告設定・Amazon 連携の戻りの暗号化・Google 検証の回数制限)が本番に入った。`/health` 200、`/api/ads`(iOS)は出す前と同一、`platform=android` は空の設定、`/api/billing/session` は iOS の形で 200・Android の形で 503 `billing_unavailable`。Google Play の Secrets 2つと KV `config-android` は未作成。デプロイ後に持ち主が iPhone(公開中の iOS 版)で検索1回・Pro の表示・広告の表示・Amazon 連携済みの表示を確認し、問題なし。さらに TestFlight の版(本番サーバーにつながり、購入はサンドボックス)で「購入を復元」を行い、問題なし(Apple の購入・復元の入口 `/api/billing/verify` と資格の発行を新しいコードで通した。Apple の本番環境での新規購入は未確認)。

- 2026-12-11 サーバーの `main`(`d9e4c89`)をステージングの Worker `barcode-sedori-api-staging` へデプロイ(Version `9103759b-fc45-498c-9880-e2018e4a5c30`、前は `f6c648e6-4240-48a6-a88d-23d5da0ccd1b`)。`/health` 200、`/api/ads` は `platform` なし・`platform=android` とも 200 で空の設定、`/api/billing/session` は iOS の形で 200・Android の形は Google の Secrets 未登録のため 503 `billing_unavailable`(想定どおり)。ステージングの Secrets は課金用5つのみ(Keepa・Amazon 連携・Google Play 用は無い)。本番は未デプロイ。
- 2026-12-11 Android 版の公開手順書を全体レビューの指摘で直した: 順序をサーバーの本番デプロイ(ステージング → 本番 → `config-android`、出す前後の確認と戻し方つき)を AAB のアップロードより前に組み替え(公開前レポートが古い本番から iOS 用の広告設定を受け取るのを避ける)、購入の既定の確かめ方を内部テストのストア版 + 本番にした。ルートの `.gitignore` に `*.jks`・`*.keystore` を追加、`keytool` の前置き(`source scripts/env.sh`)を追記。`LegacyInitialFocus` で Android 8・8.1 の焦点の受け皿の既定の強調表示を切った(API 26 のエミュレータで、直す前はタッチ以外の操作で画面全体に薄い色がかぶり、直したあとはかぶらないことを確認)。
- 2026-12-11 Android 版の依頼者向け公開手順書 `docs/android-release-guide.md` を追加(公開の順序13行、署名鍵と `local.properties` とビルド、実機確認の表、データ セーフティの材料、プライバシーポリシーと審査員向け説明の下書き、依頼者が決めること)。確認済み・未確認を区別し、Google 側の事実は公式ページの URL を根拠に付けた。構成図の Android の注記を段階5 に更新。文言の総点検は iOS 前提の語が 0 件で、コードの変更なし。
- 2026-12-11 Android 8・8.1 で入力欄が勝手に入力状態になる不具合を直した(API 28 未満だけ、ウィンドウの中身の親を焦点の受け皿にする `LegacyInitialFocus`。API 26 のエミュレータで、キー入力なしの起動直後に検索欄が「キャンセル」になる状態を再現し、直したあとに解けることを確認。API 36 は変化なし)。あわせてバックアップから `app_webview` を除外(API 36 のバックアップが約 5.4MB から約 160KB に。API 26・36 で復元後に履歴・仕入れリスト・設定が残ることを確認)。
- 2026-12-11 Android 版を Android 8(API 26)のエミュレータで初めて確認し、バックアップからの復元(API 26・36)もエミュレータで確認(実機ではない。端末間の移行 `<device-transfer>` と実際の Google ドライブ経由のバックアップは未確認): `connectedDebugAndroidTest` 12 件成功、主な流れ・縮小版・暗い画面と最大文字も起動して通った(コードは変更なし)。復元後は履歴・仕入れリストが残り、秘密値・保存グラフは消えて「再連携が必要です」になる。API 26 だけ、検索欄が自動で入力状態になる現象を確認(詳細は段階5 Task 3 の報告)。
- 2026-12-11 Android 版のアプリアイコンを追加: iOS のアイコン画像の虫眼鏡を円で切り抜いた adaptive icon(前景 PNG 5 密度 + 青のグラデーションの背景)と Play ストア用 512px(`design/android/`)。作り直し用に `android/scripts/make_icon.swift` を追加し、lint の `MissingApplicationIcon` が解消した。
- 2026-12-11 Android 版にリリース署名の設定を追加: `local.properties` の `release.*` 4項目が揃えば `assembleRelease` が署名付き APK を作り、ストア用の `bundleRelease` は ID・キー・署名が欠けている(テスト用 AdMob ID のまま、鍵がリポジトリの中・相対パス・無いファイルを含む)と項目名だけを挙げて中止する。`local.properties` を UTF-8 で読むよう修正。16KB ページ(arm64-v8a・x86_64 の .so が 16384 整列)を段階3 の SDK 追加後に再確認。
- 2026-12-11 Android 版の一括出品で、結果が確認できなかった項目に「出品結果未確認」の印を残すようにした(送る直前に保存し、受理・INVALID・届いていない失敗で消す。行に警告表示、編集フォームは SKU を自動で作り直さず注意書き)。SKU が変わって二重出品になるのを防ぐ。iOS と違う点。
- 2026-12-11 Android 版の段階4b の全体レビューの修正: 仕入れリストの保存をディスクへ確定してから置き換える書き方にし(電源断で全件が消えるのを防ぐ)、読み込みに失敗して空で始まったときは案内を出す。ほかに、履歴からの一括追加の二重押し・CSV 共有の想定外の例外・設定の下位画面から戻ると先頭に戻る・入力欄の復元のずれ・出品済みの項目の SKU 表示(Amazon 上のもの)を直した。
- 2026-12-11 Android 版の段階4b(出品の設定・仕入れフォーム・仕入れタブ・CSV・出品制限バッジ・一括出品)が完了: 縮小(R8)したデバッグ版を偽サーバー相手に、新しく入れた状態から 検索 → 偽の購入 → 偽の連携 → 仕入れフォーム → 履歴から追加 → 編集 → CSV → 一括出品 → 出品済みタブまで通して確認し、縮小で読めなくなる型は無かった(`proguard-rules.pro` の追加なし)。README の Android の節を実装に合わせた。実機・本番サーバー・本物の Amazon での確認は段階5。
- 2026-12-11 Android 版に Amazon への一括出品を追加(仕入れタブの選択バーから、選んだ未出品の項目を表示順に 1 件ずつ出品。SKU は送る前に保存して二重出品を防ぎ、通信・認証の失敗では残りを実行せず中断し、結果のダイアログで成功・失敗の件数と理由を表示。出品中は戻るボタンも効かない全画面の進行表示)。
- 2026-12-11 Android 版の検索結果カードに「出品制限」バッジを追加(Pro かつ Amazon 連携済み・出品者 ID ありのときだけ確認し、許可申請が必要な商品に商品名の右へ警告を表示。確認は検索結果の表示を待たせず、失敗しても何も出さない)。
- 2026-12-11 Android 版の仕入れタブに、選択した項目の CSV 書き出しと共有を追加(Pro 不要。確認のあと BOM つき UTF-8 で書き、共有の一覧から送り先を選ぶ。対象は見えていて選択中の項目だけ)。
- 2026-12-11 Android 版の仕入れタブを作成(Pro で使う。一覧は未出品/出品済みに分かれ、タイトル・月/日・JAN で検索、選択して削除・コンディション変更、横スワイプで1件削除、行を押すと編集フォーム)と、履歴の選択バーからの「仕入れリストへ追加」(Pro、ASINなし・追加済みは飛ばす)を追加。選択は見えている項目だけが対象(iOS と違う点)で、保存に失敗したら画面で知らせる。
- 2026-12-11 Android 版に仕入れフォーム(仕入れ内容の画面)と、検索結果カード・商品詳細の「仕」ボタンからの入口を追加(Pro のみ。無料は鍵つきでペイウォール、追加済みは灰色のチェック): 出品価格・仕入れ価格・粗利益の明細・コンディション・SKU・数量・FBA・仕入れ日・仕入先・メモ、連携済みなら出品制限と手数料の実額を表示。開くたびに新しいフォームになり、閉じると通信を止める。
- 2026-12-11 Android 版の設定タブに「出品」節を追加(Pro のみ): 出品説明文テンプレート、SKUフォーマット(部品の上へ移動・下へ移動・削除、プレビュー、重複防止)、FBA の既定、配送料を引いた最安値自動入力、送料設定(配送料・発送費用)、仕入先。無料はペイウォールへの鍵つき1行。
- 2026-12-11 Android 版: 課金の保存も、購入・復元の操作のときだけ鍵の作り直しを許す(約15分ごとの更新や自動の同期は作り直さない)。連携・Keepa キーの保存後は3つの秘密値を保存先から読み直してメモリを合わせる。
- 2026-12-11 Android 版の段階4a の全体レビューの指摘を修正: 保存用の鍵の作り直し(保存の全消去)を、利用者が秘密値を保存する操作で、やり直しも失敗し一時的な不調と分からないときだけに絞り(課金の資格などの背景の保存では作り直さない)、作り直しで消えた側の秘密値はメモリにも反映。連携済みの検索が 502 のとき接続テストへの案内を追加。連携完了の案内を遅れた戻りで上書きしない・戻りの入口の起動フラグ・連携解除で接続テストを取り消す・テストの補強。
- 2026-12-11 Android 版の段階4a 完了(Amazon 連携・Keepa 連携・連携を反映した検索・オファー一覧・利益アラート)。縮小(R8)したデバッグ版で、連携(偽サーバー)→ 検索のオファー → 商品詳細 → Keepa キーの保存と接続テスト → 緑の枠まで通して確認し、リリース版は権限が段階3の9件 + `VIBRATE` だけであること・機内モードで4タブと「連携」が開くことを確認。README と構成図(SP-API 認可の図に Android の経路を追記)を更新。実機・本番サーバー・本物の Amazon 認可画面での確認は段階5。
- 2026-12-11 Android 版に利益アラート(Pro)を追加: 設定タブの「アラート設定」で、粗利益・ランキング・出品者数・定価超えの条件を決めると、検索結果のカードと履歴の行を緑の枠で囲み、振動(0.5秒を2回)で知らせる。判定は検索1回につき1回で、iOS と同じ判定(すべて満たしたとき発火。無料では判定しない)。
- 2026-12-11 Android 版にオファー一覧(出品者ごとの価格)を追加: 検索結果と商品詳細に新品・中古の2枚のパネルを置き、連携済みなら送料込みの安い順に全件(5行を超える分はパネル内でスクロール)、未連携なら簡易価格・ぼかした見本・「価格一覧はAmazon連携で表示」(鍵のアイコンは置かない。押すと連携画面)。SP-API の結果のパネルを押すと商品詳細へ。履歴にオファーを保存する(古い履歴はロック表示)。偽サーバーに `/debug/offers?many=1`(新品オファーを8件にする)を追加。
- 2026-12-11 Android 版で、Amazon 連携済みの無料利用者のグラフ取得に対応: 取得の前に5秒待ち(待っている間に別の商品へ移ると通信しない)、端末に無く1日の枠も尽きたときは通信せずに「グラフの表示は1日◯回まで。Proなら無制限」のボタンでペイウォールへ案内。取得で最後の1回を使っても、いま取れたグラフは表示し続ける。
- 2026-12-10 Android 版の検索に Amazon 連携・Keepa キーの有無を反映: 連携済みなら無料枠なし・待ち時間1秒(Pro + 自前の Keepa キーも1秒)。無料枠切れの表示に「Amazon連携でスキャン無制限」、待ち時間の表示に連携の案内、混雑カードに連携(未連携)/Keepa キー設定(連携済みの Pro でキー未設定)の案内を追加。偽サーバーのグラフ取得は、連携済み(連携ヘッダー付き)なら1消費して今の残量を返し(0なら429)、未連携は消費せず今の残量を返す。
- 2026-12-10 Android 版に Keepa 連携の画面を追加(設定 →「連携」→「Keepa連携」。Pro のみ。無料のときは鍵つきの行からペイウォールが開く)。自分の Keepa API キーを「保存」で確定し、「キーを削除」と接続テスト(残トークン数を表示)ができる。キーは常に伏せ字で、入力中の文字列は画面の保存状態に載せず、画面を閉じると保存済みの値に戻る。設定タブの下位画面の切り替えを `SettingsRoute` に整理。偽サーバーに `/api/keepa-test` を追加。
- 2026-12-10 Android 版に Amazon 連携の画面を追加(設定 →「連携」→「Amazon連携」。ログイン・連携を解除・接続テスト)。戻りは画面の無い専用の入口が受け、暗号化された結果だけを受け付ける。偽サーバーに `/oauth/login`・`/debug/oauth`・`/api/spapi/test` を追加。
- 2026-12-10 検索結果の価格一覧カード(Amazon未連携時)から鍵アイコンを削除し、「価格一覧はAmazon連携で表示」の文言だけにした(次のビルドから反映)。
- 2026-12-10 Amazon連携トークン付き検索にIP単位の回数制限(1分60回)と、認証に失敗したトークンの5分間の記憶を追加(偽トークンの大量送信でAmazonから制限されるのを防ぐ)。
- 2026-12-10 Android 版の段階3の全体レビューの修正: 前面復帰の購入の再確認は、同じ購入を直近 15 分以内に Pro と確認していれば省く(サーバーの Google 検証の上限を使い切らないため)。起動直後は最初の購入の確認が終わるまで(上限 3 秒)広告を待たせる。確認・更新が 401 のときは新しいセッションで 1 回やり直し、失敗してから Pro を外す。Pro になったら開いているペイウォールを閉じる。リワードの処理中は前面復帰の残量の取り直しをしない。
- 2026-12-10 Android 版の段階3(課金・広告・計測)が完了: 縮小(R8)したデバッグ版を偽サーバー相手に通しで確認し(偽の購入で Pro になる・広告・偽サーバーの `/debug/grant` によるリワードの付与・計測のイベント。AdMob の SSV(Google → サーバー)による付与は未確認)、リリースビルド・権限・ネイティブライブラリ(段階1と同一)も点検。README・構成図(Android の Google Play Billing / AdMob / PostHog の線)・`docs/BILLING-OPERATIONS.md`(Android アプリ側の動き)を実装に合わせた。実機・本番での購入と広告の確認は未実施。
- 2026-12-10 Android 版のデバッグビルドに開発者向けの区画を追加: 「【開発用】Proとして扱う」スイッチ(画面だけ Pro。再起動なしで切り替わる)と「無料枠クォータをリセット」(`local.properties` の `debug.adminToken` が必要。リリースビルドには項目も値も入らない)。偽サーバーに `/api/admin/quota-reset` を追加。
- 2026-12-10 Android 版にリワード広告を追加: 無料のスキャン枠を使い切ると「動画を見てスキャンを続ける」を表示し、最後まで見ると(サーバーが Google の通知を受けて付与した)枠が増えるのを最大12秒待って反映(間に合わなければ案内を出す)。広告は先読みし、準備できなければ15秒で諦めて案内。Pro では出さず SDK も動かさない(先読みも、起動直後の購入の確認が済むまで待つ)。リリース版は広告の設定にリワードの枠が無い・アプリ ID が未設定なら出さない。偽サーバーに `/debug/quota`・`/debug/grant` とリワード枠を追加。
- 2026-12-10 Android 版に AdMob のアダプティブバナーを追加: 次世代広告 SDK(ads-mobile-sdk 1.7.0)で、サーバーが `admob` と指定した枠に枠幅に合わせたバナーを表示(高さは読み込み前から確保。Pro では動かさない(起動直後は最初の購入の確認が済むまで待つ)。アプリ ID は `local.properties` の `admob.appId`。デバッグ版は空なら Google のテスト用 ID、未設定のリリースビルドは AdMob を出さずビルド時に警告)。あわせて、外部ブラウザで開く URL の判定でスキームの大文字小文字を区別しないよう修正。
- 2026-12-10 Android 版に広告設定の取得と自社広告の枠を追加: サーバーから広告の設定を取得して保存し(起動時に保存分を即反映)、自社広告の画像バナーを検索(下端)・履歴・仕入れ(下端)・設定(上端)の4つの枠に表示。Pro では出さず、キーボード表示中は検索の枠を隠す。表示・クリックを計測(AdMob の広告は次のタスク)。
- 2026-12-10 Android 版にペイウォールと設定のプラン区画、Pro への導線を追加: 画面全体のペイウォール(価格・無料体験・購入・復元・プライバシーポリシー)を、設定・無料枠切れの表示・OCR 上限のダイアログ・無料枠切れの検索から開く。設定の先頭に「プラン」区画(現在のプラン・アップグレード・購入を復元・定期購入を管理)を追加。
- 2026-12-10 Android 版に Google Play Billing の実装とアプリへの組み込みを追加(購入画面は未実装): 商品情報(価格・無料体験の期間)と購入の状況を Play から読み、無料体験つきの特典を優先して選ぶ。Pro かどうかはサーバーの応答だけで決める。デバッグビルドには偽の課金(起動 extra `debugFakeBilling`)と偽サーバーの課金経路を追加し、リリースでは動かない。
- 2026-12-10 Android 版に購入・復元・購入状態の再確認の流れを追加(画面と Google Play の実装は未着手): 起動・前面復帰・購入・復元・購入通知のたびに、Play の購入をサーバーで確認して Pro を決める。購入直後の確認失敗は同じ購入情報で3回やり直し、Play に問い合わせられないときは Pro の状態を変えない。
- 2026-12-10 Android 版に課金の通信と利用資格の部品を追加(画面は未実装): Pro のセッション作成・購入の検証・更新をサーバーとやり取りし、資格を暗号化して端末に保存して、API 用ヘッダーを作る。Pro かどうかはサーバーが返した値だけで決め、障害時は保存済みの資格と Pro を保つ。
- 2026-12-10 Android 版にレビュー依頼を追加: 検索10回以上・利用2日以上などの条件(iOS と同じ値)を満たすと、起動2.5秒後に Google Play のアプリ内レビューを1回依頼する。設定の「レビューを書く」は Play ストアのページを開くだけ。
- 2026-12-10 Android 版に行動計測(PostHog)を追加: 送るイベントは閉じた型だけ(検索コード・エラー文言などは型の上で入れられない)で、キーは local.properties からリリースビルドにだけ入れる。キーが無いリリースと、デバッグビルドは本番へ送らない。
- 2026-12-10 Android 版の段階1の全体レビューの指摘を修正: 履歴タブが履歴の変更(全削除・新しい検索)に追従する、検索結果を履歴の書き込みより先に表示する、端末側だけで無料枠が尽きたときサーバーの残量を取り直す(`GET /api/quota`)、リンクボタン 1 個を 72dp までにして右寄せ(詳細は左寄せ)・告知カードを 400dp までにする、タブを切り替えても検索欄・設定の下位画面が残る、ほか小修正(取り直しは検索の通信中は行わない、検索欄の案内文を1行にする)。エミュレータで確認した範囲のみで、実機・本番サーバーは未確認。
- 2026-12-10 Android 版の段階1(検索の中核)が完了: 仕上げとして、幅 320〜360dp・文字 1.3 倍で結果カードのリンクボタンが縦長に潰れないよう下の行へ回す、検索欄の入力と設定の編集中の選択を画面回転後も残す、スイッチ行にスイッチの役割を付けた(TalkBack での読み上げは未確認)、リリース(R8)で ML Kit の初期化が壊れる問題の keep ルール、lint の無視をマニフェストだけに絞る、を実施。エミュレータ(幅広・横向き・縮小版・リリース版を機内モードで起動)で確認した範囲のみで、実機でのスキャン・OCR の読み取りと本番サーバーでの検索は未確認・未実施。

- 2026-12-10 Android 版に告知ポップアップを追加: 起動後に1回だけサーバーの告知を取得し、未読なら2秒後に画面全体へ重ねて表示(通常は青、警告は橙。本文は長くてもカード内でスクロール、URL の行から外部ブラウザを開ける)。暗幕を押しても閉じず、「閉じる」か戻る操作で閉じて既読になる。取得に失敗したら何も出さない。開発用の偽サーバーに /debug/notice を追加。
- 2026-12-10 Android 版に設定画面を追加: 検索の区画(リンクボタン設定=表示する4つの選択と型番検索の切替、バイブレーション、検索履歴の削除=履歴・保存グラフ・グラフのキャッシュを消去)とサポートの区画(お知らせ、ご意見・お問い合わせ=アプリ版・OS・機種・プラン・連携の有無だけを付けて開く)。デバッグビルドだけ「ダミー履歴を5,000件生成」。戻る操作で下位画面 → 設定の順に閉じる。履歴行の文字の収め方のキャッシュが効かない問題も直した。
- 2026-12-10 Android 版に履歴タブと商品詳細を追加: 履歴の一覧(サムネイル・直近1年のランキングのミニグラフ・検索日・コード・順位・価格)、タイトル/月日/JAN の検索、複数選択での削除、行を押すと商品詳細(ヘッダー・リンクボタン・保存済みグラフを通信なしで表示)。戻る操作で削除の確認 → 商品詳細 → 選択モードの順に1段ずつ閉じる。iOS と違い、検索結果の表示中に削除した行は検索結果からも消える。
- 2026-12-10 Android 版にスキャナーを追加: 背面カメラ(CameraX)でバーコード(EAN-13/UPC-A)を読み取り、OCR モード(ML Kit・端末内)では 0.3 秒に1回まで文字からコードを抽出。検出箇所を緑の枠で囲み、カメラの許可がなければ OS のダイアログで1回だけ求め、拒否時は設定アプリへの案内を重ねる。依存に CameraX 1.7.0 と ML Kit(barcode-scanning 17.3.0・text-recognition 16.0.1、同梱版)を追加。
- 2026-12-10 Android 版の検索タブに価格推移グラフを追加: 価格(Amazon・新品・中古)とランキングを重ねた階段状のグラフ、出品者数のグラフ、凡例、期間切替(1ヶ月/3ヶ月/1年/全期間)。Compose の Canvas で描き(新しい依存なし)、取得に失敗したら「タップして再読み込み」。開発用の偽サーバーに /debug/graph(500 と起伏のあるデータの切り替え)を追加。
- 2026-12-10 Android 版に検索タブの画面を追加: 検索バー(ISBN/JAN の手入力)・結果カード(商品画像・タイトル・順位)・リンクボタン(アプリ内ブラウザで開く)・混雑カード・枠切れ表示・「あと◯秒」表示。カメラとグラフは次のタスクで入れる。画面確認用の開発専用の偽サーバー `android/scripts/fake_server.py` も追加(依存は Coil と androidx.browser)。
- 2026-12-09 Android 版の土台(段階0)を `android/` に追加: 検索・履歴・仕入れ・設定の4タブの枠、Material 3 のテーマ(ダーク対応)、設定の保存、API クライアント、デバッグ版の接続テスト。画面の中身はまだ無く、アプリは未公開。
- 2026-12-09 全体レビューの指摘対応: Google 購入検証だけに専用の回数制限(ネットワーク /64 単位10回/分、全体300回/分・50,000回/日)、Google 認証失敗(400/401)を `billing_not_configured` にして診断ログへ出す、運用手順書の撤退手順などを訂正。**未デプロイ**。Apple 向けは不変。
- 2026-12-09 Amazon 連携の戻りを Android 向けに暗号化(`/oauth/login?platform=android&pk=…` でアプリの公開鍵を state に署名付きで埋め込み、コールバックは ECDH+HKDF+AES-GCM の `v=2` リンクで返す)。**未デプロイ**。iOS 向け(3要素 state・平文リンク)は不変。
- 2026-12-09 広告設定をプラットフォーム別に取得できるようにした(`GET /api/ads?platform=android` は KV の `config-android` を返し、無ければ空設定で `config` へは落とさない。`platform` 無しの iOS は不変)。**未デプロイ**で、KV の `config-android` キーも未作成。
- 2026-12-09 Android 版に向けたサーバー側の下地として Google Play の購入検証ルート(`POST /api/billing/google/verify`、`/api/billing/session` の `platform: android`)を追加。**未デプロイ**で、本物の Google Play API では未検証(ライセンステスターでの実購入確認が必要)。Apple 向けの挙動は変更なし。
- 2026-11-23 Keepaトークン残量が60を下回るとSlack(#keepaトークン通知)へ通知(1時間に1回まで)。Webhook URLはsecret `SLACK_WEBHOOK_URL`。

- 2026-10-12 バージョンを 1.0.3 (build 21) へ更新し TestFlight 用にアップロード。1.0.2 は承認・公開済み。
- 2026-10-12 Keepa 経路の検索結果に `feeInfo`(カテゴリの販売手数料率・成約料の有無)を追加して本番デプロイ(Worker Version `8a65a28d`)。アプリは Keepa の最安値で出品価格を自動入力し、カテゴリ別の手数料率で概算(build 21 に収録)。デプロイ前に `wrangler.jsonc` の `UNITS_PER_AD` を本番値の10へ合わせた。
- 2026-10-09 ATT を初回起動時(カメラ許可確定の約1秒後)に直接要求する方式へ変更(審査対応、build 20)。Amazon SP-API アプリ掲載審査で名前・ロゴ・価格の不一致を指摘され、正しいロゴを `design/amazon-listing/` に用意(対応結果は未確認)。
- 2026-10-07 ATT の事前説明ダイアログから先送りの選択肢を削除(build 18、5.1.1 対応)、その後ダイアログ自体を廃止して検索成功4回目に ATT を直接要求(build 19)。
- 2026-10-05 課金画面を審査 3.1.2(c) に合わせて修正。請求額を最も目立つ表示にし、購入ボタン内に請求額と無料体験期間、ボタン下に体験中の解約案内を表示(build 15〜17)。
- 2026-10-03 1.0.2 (build 14) を審査提出。日本語ローカライズ(`developmentLanguage: ja`、`ja.lproj`)、検索欄・履歴欄の入力中キャンセルボタン、レビュー依頼条件の緩和(検索10回・起動2日)を収録。審査では3回却下され、build 20 までで対応して承認・公開。
- 2026-10-03 ASO を見直し。タイトル「せどり・仕入れリサーチ - セラーレンズ」、サブタイトル「バーコードでAmazon相場・利益計算・ランキング」、キーワードを変更し、スクリーンショット全8枚を新デザイン(#4169E1)へ刷新。
- 2026-10-03 App Store Connect API の鍵を再発行して再設定。購入検証の企画書を「本番反映済み・公開中」に更新。
- 2026-09-11 スキャン履歴を100件ずつのファイルに分割保存し、履歴の各行に直近1年のランキングミニグラフを追加(1.0.1 build 11〜13)。Sandbox の Pro に共有100要求/日制限を課していた処理を撤去(`977d988`)。
- 2026-09-10 Pro 購入のサーバー検証を本番に反映(1.0.1 build 10)。Workers で Apple の OCSP 確認が失敗する問題を標準 fetch のアダプターで解消、通知 V2 を本番・Sandbox とも登録、ステージング Worker を公開。
- 2026-09-10 iOS 16 で履歴一覧が先頭商品を取り違える問題を、`List` から `ScrollView` + `LazyVStack` への移行で解消。AdMob バナーを広告枠の実幅に合わせるアダプティブサイズへ変更。
- 2026-09-09 Amazon 連携の受け取りを `ASWebAuthenticationSession` に変更。SP-API の OAuth を掲載承認後の Published 版へ切り替え。AdMob を本番 ID へ切り替え(KV `version:10`)。Pro 購入のサーバー検証(BillingDO ほか)を実装。
- 2026-09-09 までに 1.0 (build 9) が審査を通過して公開。
- 2026-08-31 ATT の審査指摘(Guideline 2.1)への返信文を作成、ビルド 9 に審査メモを合わせて再提出。
- 2026-08-23 履歴一覧の価格行に出品者数を表示(「新品:¥11849(出品者40人)」形式)。Keepa 経路の履歴で出品者数が出ない不具合を修正(build 7〜9)。
- 2026-08-22 グラフを端末に永続化して履歴から見返せるようにし、履歴の保存上限を5,000件に設定。
- 2026-08-21 審査 5.6 対応: Amazon 連携による7日間 Pro お試しを廃止し、StoreKit の導入オファー(7日間無料)へ移行。同日、Keepa キャッシュを L1/L2 の2段構成にしてグラフの TTL を6時間へ延長、検索の7秒待ちに理由と解消手段を表示。
- 2026-08-20 App Store Connect API クライアント(`tools/appstore-connect/`)を追加。無料枠の管理者向けリセット API と DEBUG 用ボタンを追加。無料枠5回目でグラフだけ消える不具合を修正。
- 2026-08-16 初回審査へ提出(build 2〜6、Guideline 2.1 で却下され再提出)。OAuth state を署名付きの自己完結トークンに変更。「商品」タブを「履歴」タブへ改名。
- 2026-08-15 アプリアイコンを新ロゴへ差し替え、iPad 扱いになる設定を修正。商品タブで利益アラート該当商品を緑枠で表示。
- 2026-08-14 アプリ名を「セラーレンズ」、Bundle ID を `jp.sellira.sellerlens` に変更。`PrivacyInfo.xcprivacy` がバンドルに入っていなかった不具合と、再インストールで出品者 ID が失われ出品系が黙って無効になる不具合(出品者 ID を Keychain へ移行)を修正。PostHog を導入。
- 2026-08-13 サーバー駆動の障害告知ポップアップと対話式スクリプト `npm run notice` を追加。仕入れリストの CSV 書き出し、カメラのピント・近距離対応を追加。
- 2026-08-09 レビュー依頼、スキャン成功時の振動設定の分離、設定タブの再編、Amazon 連携画面の集約、商品詳細・仕入れ内容のレイアウト刷新。
- 2026-08-05 〜 08-08 端末 ID を必須化しクライアント IP 単位のレート制限を追加。Keepa のキューを撤去してリクエスト・コアレッシングを導入。送料の名前付きプリセットと「最安値−配送料」の自動入力を追加。
- 2026-07-31 フリーミアム v2(無料枠ユニットとリワード広告)を実装。07-30 にサーバー管理型の広告配信(`/api/ads`)を実装。
- 2026-07-21 〜 07-29 利益アラート、仕入れリスト・出品フォーム・一括操作、出品制限チェック、SKU の重複防止、手数料と粗利益の表示を実装。
- 2026-07-14 〜 07-19 フリーミアム化(サーバー側プランゲート、StoreKit 2、AdMob)を開始、Cloudflare Workers 移行計画を作成、アプリ名を「アマレンズ」に決定。
- 2026-07-02 〜 07-05 初期版。インストアコード対応を廃止して OCR 検索を追加(v2)、Keepa グラフと価格・ランキング表示を追加(v3〜v6)。07-03 に LP を追加。
