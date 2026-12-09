# Android版 段階0: 環境と土台 Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** この Mac で Android アプリをビルド・テスト・エミュレータ実行できるようにし、`android/` に、4タブの枠・設定の保存・端末識別子・API クライアントを備えた、起動してサーバーと疎通できるアプリの土台を作る。

**Architecture:** 単一モジュール `android/app`。パッケージは iOS のフォルダと同じ分け方(`api` / `models` / `store` / `ui`)にし、iOS の1ファイルに Kotlin の1ファイルを対応させる。iOS の `.shared` シングルトンは、`Application` が1回だけ作る `AppContainer` に置き換える。保存処理と通信はインターフェース越しにして、JVM の単体テストで偽物に差し替えられるようにする。

**Tech Stack:** Kotlin、Jetpack Compose + Material 3、Gradle(Kotlin DSL、バージョンカタログ)、OkHttp、kotlinx.serialization、DataStore (Preferences)、Android Keystore。テストは JUnit 4 + kotlinx-coroutines-test + OkHttp MockWebServer。

**Spec:** `docs/superpowers/specs/2026-12-09-android-version-design.md`(5.1〜5.3、5.5、5.8、8章の段階0)

## Global Constraints

- iOS 版のソース(`ios/BarcodeSedori/Sources/`)が仕様書。文言・既定値・判定は iOS の該当ファイルを読んで同じにする。iOS に無い挙動を発明しない。
- `ios/` と `server/` 以下のファイルを変更しない。
- アプリ ID と namespace は `jp.sellira.sellerlens`。デバッグビルドにも `applicationIdSuffix` を付けない。表示名は「セラーレンズ」。
- `minSdk = 26`、`compileSdk = 37.1`(2026-12-09 変更: 最新安定版の Compose BOM が compileSdk 37.1 以上を要求するため。実行時の挙動を決める targetSdk は 36 のまま)、`targetSdk = 36`、`versionCode = 1`、`versionName = "1.0.0"`。縦向き固定。
- 依存ライブラリのバージョンは着手時点の最新安定版を公式ドキュメントで確認し、`android/gradle/libs.versions.toml` に1か所で書く。
- アプリに入れてよい依存: Compose BOM 配下(ui、material3、ui-tooling)、activity-compose、lifecycle(viewmodel-compose、runtime-compose)、datastore-preferences、OkHttp、kotlinx-serialization-json、kotlinx-coroutines-android。テスト用に JUnit 4、kotlinx-coroutines-test、OkHttp MockWebServer。これ以外を足すときは実装せずに報告する(Hilt、Retrofit、Room、Robolectric は入れない)。
- 秘密値をコミットしない。`android/local.properties`、`*.jks`、`*.keystore` は git 管理外にする。
- デバッグ専用の機能は `BuildConfig.DEBUG` で囲むか `src/debug/` に置き、リリースビルドに含めない。
- 画面に「App Store」「Apple ID」「iPhone」を書かない。
- コミットは main ブランチへ。コミットのたびに `git push origin main`。コミットメッセージは日本語。
- コマンドはすべて `android/` で `source scripts/env.sh` を実行したシェルで行う(Task 1 で作る)。
- 設計書と矛盾する変更が必要になったら、実装せずに報告する。

## Review Focus

仕様が暗に求めているが、放っておくとテストされない入力・状況。各行のテストは担当タスクに入れてある。

1. **通信できない**(機内モード、タイムアウト、接続拒否)→ アプリは落ちず、`ApiError.Underlying` になる。(Task 5)
2. **保存した秘密値を復号できない**(バックアップからの復元、鍵の消失、壊れたデータ)→ 落ちずに「未設定」として扱う。(Task 3)
3. **ANDROID_ID が取れない、または既知の不良値**(`9774d56d682e549c`)→ 乱数の識別子を作って保存し、以後は同じ値を返す。(Task 2)
4. **サーバーの応答に知らない項目がある、または項目が欠けている**(新しいサーバー / 古いサーバー)→ 読み取りに成功する。(Task 5)
5. **サーバー URL の設定が不正、または末尾にスラッシュがある**(デバッグビルドで手入力)→ 不正なら `ApiError.InvalidBaseUrl`、末尾スラッシュは二重にならない。(Task 5)

---

### Task 1: 開発環境の導入と、ビルドできる雛形

**Files:**
- Create: `android/settings.gradle.kts`、`android/build.gradle.kts`、`android/gradle.properties`、`android/gradle/libs.versions.toml`
- Create: `android/gradlew`、`android/gradlew.bat`、`android/gradle/wrapper/gradle-wrapper.jar`、`android/gradle/wrapper/gradle-wrapper.properties`
- Create: `android/app/build.gradle.kts`、`android/app/proguard-rules.pro`
- Create: `android/app/src/main/AndroidManifest.xml`、`android/app/src/debug/AndroidManifest.xml`、`android/app/src/debug/res/xml/network_security_config.xml`
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/MainActivity.kt`
- Create: `android/app/src/main/res/values/strings.xml`、`android/app/src/main/res/values/themes.xml`
- Create: `android/app/src/test/kotlin/jp/sellira/sellerlens/SmokeTest.kt`
- Create: `android/scripts/env.sh`、`android/.gitignore`

**Interfaces:**
- Produces: `source android/scripts/env.sh` で `JAVA_HOME` と `ANDROID_HOME` が設定され、`./gradlew` が動く。以後の全タスクがこれを前提にする。

前提: 依頼者は、この Mac への導入(Homebrew で JDK 17、Gradle、Android SDK コマンドラインツール。SDK 本体と合わせて約8〜12GB)と、Android SDK のライセンスへの同意を承認済みである。承認が無ければこのタスクを始めない。

- [ ] **Step 1: ツールを導入する**

```bash
brew install openjdk@17 gradle
brew install --cask android-commandlinetools
```

`sudo` のパスワードを求められたら、入力せずに中断して報告する。

- [ ] **Step 2: `android/scripts/env.sh` を作る**

```bash
#!/bin/sh
# Android のビルドに必要な環境変数。使い方: source scripts/env.sh
export JAVA_HOME="${JAVA_HOME:-$(brew --prefix openjdk@17)/libexec/openjdk.jdk/Contents/Home}"
export ANDROID_HOME="${ANDROID_HOME:-$(brew --prefix)/share/android-commandlinetools}"
export PATH="$JAVA_HOME/bin:$ANDROID_HOME/platform-tools:$ANDROID_HOME/emulator:$PATH"
```

- [ ] **Step 3: SDK を導入する**

```bash
cd android && source scripts/env.sh
sdkmanager --list | grep -E "platforms;android-36|build-tools;36|system-images;android-36;google_apis;arm64"
yes | sdkmanager --licenses
sdkmanager "platform-tools" "platforms;android-36" "build-tools;<上の一覧にある36系の最新>" "emulator" "system-images;android-36;google_apis;arm64-v8a"
avdmanager create avd -n sellerlens_api36 -k "system-images;android-36;google_apis;arm64-v8a" -d pixel_7
```

Run: `java -version && adb version && sdkmanager --list_installed`
Expected: Java 17、adb のバージョン、上の5パッケージが表示される

- [ ] **Step 4: 失敗するテストを書く**

`SmokeTest.kt`:

```kotlin
class SmokeTest {
    @Test fun applicationIdIsFixed() {
        assertEquals("jp.sellira.sellerlens", BuildConfig.APPLICATION_ID)
        assertEquals("1.0.0", BuildConfig.VERSION_NAME)
        assertEquals(1, BuildConfig.VERSION_CODE)
    }
}
```

- [ ] **Step 5: Gradle の雛形を作る**

- Gradle Wrapper は `gradle wrapper --gradle-version <採用する AGP が対応する最新版>` で生成する。
- `app/build.gradle.kts`: Global Constraints の値。`buildFeatures { compose = true; buildConfig = true }`。プラグインは Android application、Kotlin Android、Kotlin Compose、Kotlin serialization。
- `AndroidManifest.xml`: `INTERNET` 権限、`android:label="@string/app_name"`(「セラーレンズ」)、`MainActivity` に `android:screenOrientation="portrait"` と `android:exported="true"`、`android:usesCleartextTraffic="false"`。
- `src/debug/`: デバッグビルドだけ、`10.0.2.2` と `localhost` への平文通信を許可する(iOS の `NSAllowsLocalNetworking` に当たる。ローカルの `wrangler dev` へつなぐため)。
- `MainActivity`: Compose で「セラーレンズ」と表示するだけ。
- `android/.gitignore`: `.gradle/`、`local.properties`、`*.jks`、`*.keystore`、`.kotlin/`、`captures/`。(`build/` はリポジトリ直下の `.gitignore` で除外済み。)

- [ ] **Step 6: ビルドとテストの成功を確認する**

Run: `cd android && source scripts/env.sh && ./gradlew assembleDebug testDebugUnitTest lintDebug`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 7: エミュレータで起動を確認する**

```bash
emulator -avd sellerlens_api36 -no-window -no-audio -no-boot-anim &   # バックグラウンドで起動
adb wait-for-device && adb shell 'while [ "$(getprop sys.boot_completed)" != "1" ]; do sleep 2; done'
./gradlew installDebug && adb shell am start -n jp.sellira.sellerlens/.MainActivity
adb exec-out screencap -p > <スクラッチパッド>/stage0-task1.png
```

Expected: スクリーンショットに「セラーレンズ」が表示されている。`adb logcat -d -s AndroidRuntime:E` が空。

- [ ] **Step 8: コミット**

```bash
git add android
git status --short   # local.properties、build/、.gradle/ が含まれていないことを確認
git commit -m "Android版の雛形を追加(Kotlin + Jetpack Compose、ビルドとテストが通る状態)"
git push origin main
```

---

### Task 2: 端末識別子

**Files:**
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/store/DeviceIdentifier.kt`
- Test: `android/app/src/test/kotlin/jp/sellira/sellerlens/store/DeviceIdentifierTest.kt`

**Interfaces:**
- Produces:
  - `fun deriveDeviceId(androidId: String?): String?`(トップレベル関数)
  - `fun interface FallbackIdStore { fun getOrCreate(create: () -> String): String }`
  - `class DeviceIdentifier(androidId: String?, fallback: FallbackIdStore)`、`val current: String`
  - `class SharedPrefsFallbackIdStore(context: Context) : FallbackIdStore`(SharedPreferences のファイル名 `device`、キー `device.identifier`)

仕様(設計書 5.5):
- `deriveDeviceId`: 前後の空白を除いた `androidId` が空、または `9774d56d682e549c` のとき `null`。それ以外は `UUID.nameUUIDFromBytes("jp.sellira.sellerlens.device:$androidId".toByteArray(Charsets.UTF_8)).toString()`。
- `DeviceIdentifier.current`: `deriveDeviceId` の結果があればそれ。無ければ `fallback.getOrCreate { UUID.randomUUID().toString() }`。コンストラクタで1回だけ決め、同じインスタンスは常に同じ値を返す。
- この値は `X-Device-Id` とリワード広告の `custom_data` の両方に使う。別の値を作る経路を足さない。

- [ ] **Step 1: 失敗するテストを書く**

```kotlin
@Test fun sameAndroidIdGivesSameUuid() {
    assertEquals(deriveDeviceId("abc123"), deriveDeviceId("abc123"))
    assertNotEquals(deriveDeviceId("abc123"), deriveDeviceId("abc124"))
    assertEquals(36, deriveDeviceId("abc123")!!.length)
}
@Test fun derivedIdDoesNotContainAndroidId() { assertFalse(deriveDeviceId("abc123")!!.contains("abc123")) }
@Test fun missingOrKnownBadAndroidIdGivesNull() {  // Review Focus 3
    for (bad in listOf(null, "", "   ", "9774d56d682e549c")) assertNull(deriveDeviceId(bad))
}
@Test fun fallsBackToStoredRandomIdAndKeepsIt() {   // Review Focus 3
    val store = FakeFallbackStore()
    val first = DeviceIdentifier(null, store).current
    assertEquals(first, DeviceIdentifier(null, store).current)
    assertEquals(1, store.createCalls)
}
@Test fun doesNotTouchFallbackWhenAndroidIdIsUsable() {
    val store = FakeFallbackStore()
    DeviceIdentifier("abc123", store).current
    assertEquals(0, store.createCalls)
}
```

- [ ] **Step 2: 失敗を確認する**

Run: `./gradlew testDebugUnitTest --tests '*DeviceIdentifierTest'`
Expected: FAIL(未定義)

- [ ] **Step 3: 実装する**

- [ ] **Step 4: 成功を確認する**

Run: `./gradlew testDebugUnitTest --tests '*DeviceIdentifierTest'`
Expected: PASS

- [ ] **Step 5: コミット**

```bash
git add android/app/src
git commit -m "Android: 端末識別子(ANDROID_ID由来、取れない端末は乱数を保存)を追加"
git push origin main
```

---

### Task 3: 秘密値の保存(SecureStore)

**Files:**
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/store/SecureStore.kt`
- Create: `android/app/src/main/res/xml/data_extraction_rules.xml`、`android/app/src/main/res/xml/full_backup_content.xml`
- Modify: `android/app/src/main/AndroidManifest.xml`(`android:dataExtractionRules` と `android:fullBackupContent` を指定)
- Create: `android/app/src/test/kotlin/jp/sellira/sellerlens/fakes/InMemorySecureStore.kt`
- Test: `android/app/src/test/kotlin/jp/sellira/sellerlens/store/SecureCodecTest.kt`

**Interfaces:**
- Produces:
  - `interface SecureStore { fun get(key: String): String?; fun set(key: String, value: String): Boolean; fun delete(key: String) }`
  - `class SecureCodec(private val key: () -> SecretKey)`、`fun encrypt(plain: String): String`、`fun decrypt(encoded: String): String?`
  - `class KeystoreSecureStore(context: Context) : SecureStore`
  - テスト用: `class InMemorySecureStore : SecureStore`(以後のタスクのテストが使う)

仕様(設計書 5.3):
- `SecureCodec`: AES-256-GCM。`encrypt` は 12バイトの乱数 IV ‖ 暗号文(タグ込み)を Base64 にして返す。`decrypt` は、形式が違う・鍵が違う・改ざんされている、のどの場合も例外を投げずに `null` を返す。
- `KeystoreSecureStore`: 鍵は Android Keystore の別名 `sellerlens.secure.v1`(AES、GCM、256ビット、ユーザー認証は不要)。値は SharedPreferences のファイル `secure_store` に保存する。`get` で復号に失敗したらその項目を削除して `null` を返す。
- バックアップ: `secure_store` と `device`(Task 2)の2ファイルを、クラウドバックアップと端末間移行の両方から除外する。それ以外(設定、後の段階で作る履歴・仕入れリスト)は対象に残す。

- [ ] **Step 1: 失敗するテストを書く**

`SecureCodecTest`(鍵は `KeyGenerator.getInstance("AES")` で作る。Keystore は JVM のテストでは使えない):

```kotlin
@Test fun roundTrip() { assertEquals("Atzr|秘密", codec.decrypt(codec.encrypt("Atzr|秘密"))) }
@Test fun sameInputGivesDifferentCiphertext() { assertNotEquals(codec.encrypt("a"), codec.encrypt("a")) }
@Test fun tamperedCiphertextGivesNull() { /* Review Focus 2: 末尾の1文字を変える */ }
@Test fun wrongKeyGivesNull() { /* Review Focus 2: 別の鍵の codec で復号 */ }
@Test fun garbageGivesNull() { for (s in listOf("", "x", "!!!not-base64!!!", "AAAA")) assertNull(codec.decrypt(s)) }
```

- [ ] **Step 2: 失敗を確認する**

Run: `./gradlew testDebugUnitTest --tests '*SecureCodecTest'`
Expected: FAIL

- [ ] **Step 3: 実装する**

- [ ] **Step 4: 成功を確認する**

Run: `./gradlew testDebugUnitTest lintDebug`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 5: コミット**

```bash
git add android/app/src
git commit -m "Android: 秘密値の暗号化保存(Android Keystore)とバックアップ除外を追加"
git push origin main
```

---

### Task 4: 設定の保存(SettingsStore の土台)

**Files:**
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/store/KeyValueStore.kt`
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/store/SettingsStore.kt`
- Create: `android/app/src/test/kotlin/jp/sellira/sellerlens/fakes/InMemoryKeyValueStore.kt`
- Test: `android/app/src/test/kotlin/jp/sellira/sellerlens/store/SettingsStoreTest.kt`

**Interfaces:**
- Consumes: `SecureStore`(Task 3)
- Produces:
  - `interface KeyValueStore { fun getString(key: String): String?; fun getBoolean(key: String): Boolean?; fun getInt(key: String): Int?; fun put(key: String, value: Any?) }`(`value` が `null` なら削除。読み取りは同期)
  - `class DataStoreKeyValueStore(context: Context, scope: CoroutineScope) : KeyValueStore`(DataStore のファイル名 `settings`)
  - `class SettingsStore(prefs: KeyValueStore, secure: SecureStore, isDebug: Boolean)`
    - `val serverURLString: StateFlow<String>`、`fun setServerURLString(value: String)`
    - `val spapiLinkEnabled: StateFlow<Boolean>`、`fun setSpapiLinkEnabled(value: Boolean)`
    - `val spapiRefreshToken: StateFlow<String>`、`fun setSpapiRefreshToken(value: String)`
    - `val spapiSellerId: StateFlow<String>`、`fun setSpapiSellerId(value: String)`
    - `val keepaApiKey: StateFlow<String>`、`fun setKeepaApiKey(value: String)`
    - `val isSpApiLinkUsable: Boolean`、`val isKeepaKeyUsable: Boolean`
    - `companion object { const val DEFAULT_SERVER_URL = "https://api.sellira.jp" }`

仕様(`ios/BarcodeSedori/Sources/Store/SettingsStore.swift` の該当部分と同じ):
- `DataStoreKeyValueStore`: 生成時に保存済みの値を1回だけ同期で読み込み、以後はメモリ上の写しから読む。書き込みはメモリへ即時反映し、ディスクへは `scope` で非同期に書く。iOS の `UserDefaults` と同じく「書いた直後に読める」ことを保証する。
- キー名は iOS と同じ文字列にする(`settings.serverURL`、`settings.spapiLinkEnabled`)。
- `serverURLString`: `isDebug` が偽なら常に `DEFAULT_SERVER_URL`(保存値を無視し、設定しても変わらない)。真なら保存値、無ければ既定値。
- 秘密値3つは `SecureStore` に保存する。キーは iOS の Keychain のアカウント名と同じ `spapi.refreshToken`、`spapi.sellerId`、`keepa.apiKey`。空文字を設定したら削除する。
- `isSpApiLinkUsable` = `spapiLinkEnabled` が真 かつ 前後の空白を除いた `spapiRefreshToken` が空でない。`isKeepaKeyUsable` = 前後の空白を除いた `keepaApiKey` が空でない。
- この段階で作るのは上の5項目だけ。iOS の残りの設定項目は、それを使う機能の段階で足す。iOS にある旧形式からの移行処理(`legacy…` のキー)は Android には不要なので作らない。

- [ ] **Step 1: 失敗するテストを書く**

```kotlin
@Test fun releaseBuildAlwaysUsesProductionServer() {
    prefs.put("settings.serverURL", "http://10.0.2.2:8787")
    val s = SettingsStore(prefs, secure, isDebug = false)
    assertEquals("https://api.sellira.jp", s.serverURLString.value)
    s.setServerURLString("http://evil.example")
    assertEquals("https://api.sellira.jp", s.serverURLString.value)
}
@Test fun debugBuildReadsAndPersistsServerUrl() {}
@Test fun secretsGoToSecureStoreNotPrefs() {
    s.setSpapiRefreshToken("Atzr|x")
    assertEquals("Atzr|x", secure.get("spapi.refreshToken"))
    assertNull(prefs.getString("spapi.refreshToken"))
}
@Test fun emptySecretDeletesEntry() {}
@Test fun secretsSurviveNewInstance() {}
@Test fun spApiLinkUsableNeedsToggleAndNonBlankToken() {
    // トグル偽+トークンあり → 偽、トグル真+空白だけ → 偽、トグル真+トークンあり → 真
}
@Test fun keepaKeyUsableIgnoresWhitespace() {}
@Test fun undecryptableSecretReadsAsEmpty() { /* secure.get が null を返す → "" */ }
```

- [ ] **Step 2: 失敗を確認する**

Run: `./gradlew testDebugUnitTest --tests '*SettingsStoreTest'`
Expected: FAIL

- [ ] **Step 3: 実装する**

- [ ] **Step 4: 成功を確認する**

Run: `./gradlew testDebugUnitTest`
Expected: PASS

- [ ] **Step 5: コミット**

```bash
git add android/app/src android/gradle/libs.versions.toml android/app/build.gradle.kts
git commit -m "Android: 設定の保存の土台(サーバーURL、Amazon連携、Keepaキー)を追加"
git push origin main
```

---

### Task 5: データ型と API クライアント

**Files:**
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/models/SearchModels.kt`、`OffersModels.kt`、`ListingModels.kt`、`GraphData.kt`、`AdModels.kt`、`NoticeModels.kt`
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/api/ApiError.kt`、`ApiClient.kt`、`BillingAuthorizer.kt`
- Create: `android/app/src/test/resources/fixtures/search-keepa.json`、`search-spapi.json`、`graph-data.json`、`ads.json`、`notice.json`
- Test: `android/app/src/test/kotlin/jp/sellira/sellerlens/api/ApiClientTest.kt`、`android/app/src/test/kotlin/jp/sellira/sellerlens/models/ModelsDecodingTest.kt`

**Interfaces:**
- Consumes: `SettingsStore`(Task 4)、`DeviceIdentifier.current`(Task 2)
- Produces:
  - `fun interface BillingAuthorizer { suspend fun authorization(force: Boolean): Map<String, String> }`、`object NoBillingAuthorizer : BillingAuthorizer`(空の Map を返す。段階3で本物に差し替える)
  - `sealed class ApiError : Exception`: `InvalidBaseUrl`、`InvalidResponse`、`Http(status: Int, body: String)`、`Decoding(cause)`、`Underlying(cause)`、`QuotaExceeded(quota: QuotaInfo?, serverMessage: String?)`、`KeepaBusy(serverMessage: String?)`、`RateLimited(serverMessage: String?)`、`FeesEstimateUnavailable(serverMessage: String?)`。`message` は `APIClient.swift` の `errorDescription` と同じ日本語。
  - `class ApiClient(settings: SettingsStore, deviceId: String, authorizer: BillingAuthorizer = NoBillingAuthorizer, isProCached: () -> Boolean = { false }, http: OkHttpClient = ApiClient.defaultHttpClient())`
    - `suspend fun search(code: String): SearchResult`
    - `suspend fun graphData(asin: String): GraphData`
    - `suspend fun quota(): QuotaInfo`
    - `suspend fun fetchAds(): AdsResponse`
    - `suspend fun fetchNotice(): ServerNotice?`
    - `suspend fun sendAdEvent(slot: String, adId: String, kind: String)`
    - `suspend fun testConnection()`
    - `suspend fun resetQuota(adminToken: String): QuotaInfo`
  - `models` の各型。Swift の `Codable` 定義と同じ名前・同じ項目。

仕様(`ios/BarcodeSedori/Sources/API/APIClient.swift` と同じ。違う点だけ明記):
- この段階で移すデータ型: `SearchModels.swift` の全部、`GraphData.swift`、`AdModels.swift`、`NoticeModels.swift`、`OffersModels.swift` の全部、`ListingModels.swift` のうち `FeeInfo` と `LandedPrices` だけ。項目名・`null` を許すかどうか・既定値は Swift と同じ。計算をするメソッドは、それを使う機能の段階で移す。
- JSON の設定: 知らない項目は無視する。`_keepaDebug` は `keepaDebug` へ対応させる。
- 知らない `codeType` は `unresolved` として読む(iOS は読み取り失敗になるが、Android では検索全体を失敗にしない)。知らない広告 `type` は iOS と同じく読み取り失敗にする。
- リクエストの共通事項: タイムアウト10秒、`Accept: application/json`、`X-Device-Id` は必ず付ける。`X-Spapi-Refresh-Token` と `X-Spapi-Seller-Id` は `isSpApiLinkUsable` のときだけ(出品者 ID は空でないときだけ)。`X-Keepa-Key` は `isProCached()` が真 かつ `isKeepaKeyUsable` のときだけ。
- `authorizer.authorization(force = false)` が返したヘッダーを付けて送る。応答が 401 で GET のときだけ、`Authorization` と `X-Billing-Session` を外し、`authorization(force = true)` のヘッダーで1回だけ再送する。POST は再送しない(出品が Amazon に届いている可能性があるため)。
- エラーの変換: 429 で `error` が `quota_exceeded` / `keepa_busy` / `rate_limited`、502 で `fees_estimate_unavailable` を、それぞれ専用の `ApiError` にする。それ以外の 2xx でない応答は `Http`。
- `fetchAds` は `GET /api/ads?platform=android` を呼ぶ(iOS との違い。設計書 5.7)。
- `resetQuota` は `POST /api/admin/quota-reset` に `X-Admin-Token` を付ける。トークンは引数で受け取り、ソースに書かない。呼び出す UI は後の段階で、デバッグビルドにだけ作る。
- `testConnection` は `GET /health` を呼び、2xx なら成功、それ以外は `ApiError` を投げる。**iOS とは意図的に変える。** iOS は `GET /api/health`(Workers には存在しない)に失敗したあと `GET /api/search?code=0000000000000` を呼ぶが、このコードはチェックデジットが正しい JAN として判定され、Keepa のトークンと無料枠を実際に消費する(2026-12-09 に `convertCode` で確認)。Android では消費しない `/health` だけを使う。
- デバッグ用のヘッダー(`X-Keepa-Debug`、`X-Keepa-Demo`)と、出品・手数料・接続テスト系のエンドポイントは、この段階では作らない(段階1・4)。
- フィクスチャ: `server/test/` のテストが検証している応答例と `server/src/routes.js` の応答の組み立てから作る。本番 API を呼んで作らない(検索は Keepa のトークンを消費する)。

- [ ] **Step 1: 失敗するテストを書く**

`ApiClientTest`(MockWebServer。`settings` は `isDebug = true` で MockWebServer の URL を設定):

```kotlin
@Test fun alwaysSendsDeviceIdAndAccept() {}
@Test fun spapiHeadersOnlyWhenLinkUsable() {}
@Test fun sellerIdHeaderOmittedWhenBlank() {}
@Test fun keepaKeyOnlyWhenProAndKeyUsable() { /* pro偽+キーあり → 無し、pro真+キー空 → 無し、pro真+キーあり → あり */ }
@Test fun searchBuildsPathAndQuery() { assertEquals("/api/search?code=9784566034600", recorded.path) }
@Test fun fetchAdsAsksForAndroidConfig() { assertEquals("/api/ads?platform=android", recorded.path) }
@Test fun trailingSlashInBaseUrlIsNotDoubled() { /* Review Focus 5 */ }
@Test fun invalidBaseUrlThrowsInvalidBaseUrl() { /* Review Focus 5: "not a url"、"" */ }
@Test fun maps429QuotaExceededWithQuota() { /* error.quota.unitsRemaining == 0、message はサーバーの文言 */ }
@Test fun maps429KeepaBusyAndRateLimited() {}
@Test fun maps502FeesEstimateUnavailable() {}
@Test fun otherErrorsBecomeHttpWithStatusAndBody() {}
@Test fun connectionFailureBecomesUnderlying() { /* Review Focus 1: server.shutdown() 後に呼ぶ */ }
@Test fun timeoutBecomesUnderlying() { /* Review Focus 1: 応答しないレスポンス + 短いタイムアウトの http を注入 */ }
@Test fun malformedJsonBecomesDecoding() {}
@Test fun getIsReplayedOnceOn401WithForcedAuthorization() { /* authorizer の force 引数の履歴が [false, true]、リクエスト2回 */ }
@Test fun postIsNotReplayedOn401() { /* resetQuota(POST)が 401 → ApiError.Http(401)、リクエストは1回だけ */ }
@Test fun fetchNoticeReturnsNullWhenNoticeIsNull() {}
@Test fun sendAdEventAcceptsEmpty204() {}
@Test fun testConnectionCallsHealthOnly() { /* パスは /health。200 → 成功。500 → ApiError.Http。/api/search は呼ばれない(リクエスト1回) */ }
@Test fun errorMessagesMatchIos() {
    assertEquals("本日の無料スキャン上限に達しました。", ApiError.QuotaExceeded(null, null).message)
    assertEquals("混み合っているので時間を空けてお試しください。", ApiError.KeepaBusy(null).message)
    assertEquals("サーバーURLが不正です。設定タブでURLを確認してください。", ApiError.InvalidBaseUrl.message)
}
```

`ModelsDecodingTest`:

```kotlin
@Test fun decodesKeepaRouteSearch() { /* fixtures/search-keepa.json: feeInfo、landedPrices、quota があり offers は null */ }
@Test fun decodesSpapiRouteSearch() { /* fixtures/search-spapi.json: offers、profitInputs、modelNumber がある */ }
@Test fun decodesKeepaDebugFromUnderscoreKey() {}
@Test fun unknownFieldsAreIgnored() { /* Review Focus 4 */ }
@Test fun missingOptionalFieldsBecomeNull() { /* Review Focus 4: {"codeType":"unresolved"} だけでも読める */ }
@Test fun unknownCodeTypeBecomesUnresolved() { /* Review Focus 4 */ }
@Test fun quotaInfoDecodesEveryShape() { /* {"unlimited":true,"reason":"pro"}、通常のquota、{"unknown":true}、{} */ }
@Test fun adsSlotsAllowNullAndBothTypes() { /* admob / custom / null。affiliates が無くても空の Map */ }
@Test fun unknownAdTypeFailsDecoding() {}
@Test fun decodesGraphDataAndNotice() {}
```

- [ ] **Step 2: 失敗を確認する**

Run: `./gradlew testDebugUnitTest --tests '*ApiClientTest' --tests '*ModelsDecodingTest'`
Expected: FAIL

- [ ] **Step 3: データ型を実装する**

- [ ] **Step 4: `ApiError`、`BillingAuthorizer`、`ApiClient` を実装する**

- [ ] **Step 5: 成功を確認する**

Run: `./gradlew testDebugUnitTest lintDebug`
Expected: `BUILD SUCCESSFUL`

- [ ] **Step 6: コミット**

```bash
git add android/app/src android/gradle/libs.versions.toml android/app/build.gradle.kts
git commit -m "Android: サーバー応答のデータ型とAPIクライアントを追加"
git push origin main
```

---

### Task 6: アプリの枠(4タブ、テーマ、疎通確認)

**Files:**
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/SellerLensApp.kt`(`Application`)、`AppContainer.kt`
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/store/AppNavigation.kt`
- Create: `android/app/src/main/kotlin/jp/sellira/sellerlens/ui/RootScreen.kt`、`ui/theme/Theme.kt`、`ui/search/SearchTab.kt`、`ui/products/ProductsTab.kt`、`ui/purchase/PurchaseTab.kt`、`ui/settings/SettingsTab.kt`、`ui/settings/SettingsViewModel.kt`
- Modify: `android/app/src/main/kotlin/jp/sellira/sellerlens/MainActivity.kt`、`android/app/src/main/AndroidManifest.xml`(`android:name=".SellerLensApp"`)
- Modify: `README.md`(冒頭の説明、ディレクトリ構成、開発環境のセットアップに「Android アプリ」、テスト、実装履歴)
- Test: `android/app/src/test/kotlin/jp/sellira/sellerlens/store/AppNavigationTest.kt`、`android/app/src/test/kotlin/jp/sellira/sellerlens/ui/settings/SettingsViewModelTest.kt`

**Interfaces:**
- Consumes: Task 2〜5 の全部
- Produces:
  - `class AppContainer(context: Context)`: `val deviceIdentifier: DeviceIdentifier`、`val secureStore: SecureStore`、`val settings: SettingsStore`、`val apiClient: ApiClient`、`val navigation: AppNavigation`。後の段階はここへ足していく。
  - `class AppNavigation`: `val selectedTab: StateFlow<Int>`、`fun selectTab(index: Int)`(0〜3 以外は無視)、`val opensAmazonLink: StateFlow<Boolean>`、`fun setOpensAmazonLink(value: Boolean)`
  - `class SettingsViewModel(settings: SettingsStore, api: ApiClient, isDebug: Boolean)`: `val connectionMessage: StateFlow<String?>`、`fun testConnection()`

仕様(`ios/BarcodeSedori/Sources/Views/RootTabView.swift`、`App/App.swift` と同じ):
- 下部タブは左から「検索」「履歴」「仕入れ」「設定」(番号 0〜3)。アイコンは Material のアイコンから、iOS の絵柄(バーコード読み取り / 箱 / カート / 歯車)に近いものを選ぶ。
- 検索・履歴・仕入れの各タブは、この段階ではタブ名を中央に表示するだけの空の画面にする。
- 設定タブ: アプリのバージョン(`1.0.0 (1)` の形)を表示する。デバッグビルドだけ、サーバー URL の入力欄と「接続テスト」ボタンを表示する。結果の文言は成功「サーバーに接続できました。」、失敗は `ApiError` の `message`。
- テーマ: Material 3。基調色 `#4169E1`。端末のダークモード設定に従う(iOS も端末設定に従っている)。
- 戻る操作: タブの最上位では既定の動作(アプリを閉じる)。
- デバッグビルドだけ、起動インテントの `debugTab`(整数 0〜3)でタブを切り替える(iOS の起動引数 `-debugTab` に当たる。エミュレータでの自動確認に使う)。

- [ ] **Step 1: 失敗するテストを書く**

```kotlin
// AppNavigationTest
@Test fun startsOnSearchTab() { assertEquals(0, AppNavigation().selectedTab.value) }
@Test fun ignoresOutOfRangeTab() { nav.selectTab(2); nav.selectTab(4); nav.selectTab(-1); assertEquals(2, nav.selectedTab.value) }

// SettingsViewModelTest(MockWebServer + kotlinx-coroutines-test)
@Test fun connectionTestReportsSuccess() { /* /health が 200 → "サーバーに接続できました。" */ }
@Test fun connectionTestReportsFailureMessage() { /* サーバー停止 → ApiError.Underlying の message */ }
```

- [ ] **Step 2: 失敗を確認する**

Run: `./gradlew testDebugUnitTest --tests '*AppNavigationTest' --tests '*SettingsViewModelTest'`
Expected: FAIL

- [ ] **Step 3: 実装する**

- [ ] **Step 4: ビルドとテストの成功を確認する**

Run: `./gradlew assembleDebug assembleRelease testDebugUnitTest lintDebug`
Expected: `BUILD SUCCESSFUL`(リリースビルドは署名なしでよい。コンパイルと R8 が通ることを確かめる)

- [ ] **Step 5: エミュレータで確認する**

```bash
./gradlew installDebug
for i in 0 1 2 3; do
  adb shell am start -S -n jp.sellira.sellerlens/.MainActivity --ei debugTab $i
  sleep 3 && adb exec-out screencap -p > <スクラッチパッド>/stage0-tab$i.png
done
adb logcat -d -s AndroidRuntime:E
```

Expected: 4枚それぞれで、該当するタブが選択されタブ名が表示されている。設定タブにバージョンと接続テストのボタンがある。logcat にクラッシュが無い。続けて設定タブの「接続テスト」をタップし(`adb shell input tap`)、「サーバーに接続できました。」が表示されることをスクリーンショットで確認する(接続先は本番の `https://api.sellira.jp/health`。Keepa も無料枠も消費しない)。

- [ ] **Step 6: README を更新する**

- 冒頭: Android 版は開発中である旨を1文。
- ディレクトリ構成に `android/` を追加。
- 「開発環境のセットアップ」に「Android アプリ」の節を追加: 導入したもの、`source scripts/env.sh`、ビルド・テスト・エミュレータ起動のコマンド。
- 「テスト」に Android の単体テストの実行方法を追加。
- 「実装履歴」の先頭に1〜2行。

- [ ] **Step 7: コミット**

```bash
git add android README.md
git commit -m "Android: 4タブの枠・テーマ・サーバー疎通確認を追加(段階0完了)"
git push origin main
```

---

## 完了の確認

- [ ] `cd android && source scripts/env.sh && ./gradlew assembleDebug assembleRelease testDebugUnitTest lintDebug` が成功する。
- [ ] エミュレータで4タブが切り替わり、接続テストが成功する(スクリーンショットあり)。
- [ ] `git status --short` が空で、`git ls-files android | grep -E "local.properties|\.jks|\.keystore|/build/"` が何も返さない。
- [ ] この計画で作ったコミットが `ios/` と `server/` 以下を1つも変更していない(`git log --stat` で各コミットを確認)。
- [ ] README に Android のセットアップ手順と実装履歴がある。
