import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
}

// android/local.properties(git 管理外)の値を読む。ファイルも項目も無ければ空文字。
fun localProp(name: String): String {
    val file = rootProject.file("local.properties")
    if (!file.exists()) return ""
    val props = Properties()
    // 日本語を含むパスも読めるよう UTF-8 で読む(InputStream だと Latin-1 になる)。
    file.reader(Charsets.UTF_8).use { props.load(it) }
    return props.getProperty(name, "").trim()
}

// BuildConfig の文字列定数として書ける形にする(" と \ と改行を壊さない)。
fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\""

// AdMob のアプリ ID。local.properties の admob.appId。デバッグ版だけ、空なら Google 公式のテスト用アプリ ID。
// リリース版は空のまま(未設定のリリースは AdMob の広告を出さない。本番にテスト用 ID を黙って出荷しない)。
fun admobAppId(): String = localProp("admob.appId")
val ADMOB_TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"

/** local.properties の署名4項目。1つでも空なら null(= 署名しない)。 */
data class ReleaseSigning(val storeFile: File, val storePassword: String, val keyAlias: String, val keyPassword: String)

fun releaseSigning(): ReleaseSigning? {
    val storeFile = localProp("release.storeFile")
    val storePassword = localProp("release.storePassword")
    val keyAlias = localProp("release.keyAlias")
    val keyPassword = localProp("release.keyPassword")
    if (storeFile.isEmpty() || storePassword.isEmpty() || keyAlias.isEmpty() || keyPassword.isEmpty()) return null
    return ReleaseSigning(File(storeFile), storePassword, keyAlias, keyPassword)
}

/** bundleRelease を止める理由。項目の名前だけを含み、値・パスを含まない。空なら問題なし。 */
fun storeBuildProblems(): List<String> {
    val problems = mutableListOf<String>()
    val admob = admobAppId()
    if (admob.isEmpty()) problems += "admob.appId が未設定です"
    else if (admob == ADMOB_TEST_APP_ID) problems += "admob.appId が Google のテスト用 ID のままです"
    if (localProp("posthog.apiKey").isEmpty()) problems += "posthog.apiKey が未設定です"
    val storeFile = localProp("release.storeFile")
    if (storeFile.isEmpty()) problems += "release.storeFile が未設定です"
    if (localProp("release.storePassword").isEmpty()) problems += "release.storePassword が未設定です"
    if (localProp("release.keyAlias").isEmpty()) problems += "release.keyAlias が未設定です"
    if (localProp("release.keyPassword").isEmpty()) problems += "release.keyPassword が未設定です"
    if (storeFile.isNotEmpty()) {
        val file = File(storeFile)
        if (!file.isAbsolute) {
            problems += "release.storeFile は絶対パスで書いてください"
        } else if (!file.isFile) {
            problems += "release.storeFile のファイルが見つかりません"
        } else {
            val repoRoot = rootProject.projectDir.parentFile.canonicalFile
            // 区切りまで含めて比べる(…/バーコードせどり (1)-other/ を「中」と誤判定しない)。
            if (file.canonicalFile.toPath().startsWith(repoRoot.toPath())) {
                problems += "release.storeFile がリポジトリの中にあります(鍵はリポジトリの外に置いてください)"
            }
        }
    }
    return problems
}

android {
    namespace = "jp.sellira.sellerlens"
    compileSdk {
        version = release(37) {
            minorApiLevel = 1
        }
    }

    defaultConfig {
        applicationId = "jp.sellira.sellerlens"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // 署名4項目が揃っているときだけ作る。揃っていなければ今までどおり署名なし。
    releaseSigning()?.let { signing ->
        signingConfigs {
            create("release") {
                storeFile = signing.storeFile
                storePassword = signing.storePassword
                keyAlias = signing.keyAlias
                keyPassword = signing.keyPassword
            }
        }
    }

    buildTypes {
        // -PminifyDebug を付けたときだけ、デバッグ版も R8 で縮小する(リリースと同じ規則・資源の縮小も同じ)。
        // 偽サーバー相手に、縮小後の JSON 変換・画像読み込み・カメラ・グラフを確かめるための切り替え。付けなければ従来どおり。
        debug {
            buildConfigField("String", "ADMOB_APP_ID", buildConfigString(admobAppId().ifEmpty { ADMOB_TEST_APP_ID }))
            // 計測のキーはリリースだけ。デバッグは本番へ送らない。-PposthogDebugHost=… のときだけ、そのホスト(偽サーバー)へ送る。
            buildConfigField("String", "POSTHOG_API_KEY", buildConfigString(""))
            // 開発用の管理トークン(無料枠リセット用)。デバッグだけ。リリースは常に空文字。
            buildConfigField("String", "DEBUG_ADMIN_TOKEN", buildConfigString(localProp("debug.adminToken")))
            buildConfigField(
                "String", "POSTHOG_DEBUG_HOST",
                buildConfigString((project.findProperty("posthogDebugHost") as String?)?.trim().orEmpty()),
            )
            if (project.hasProperty("minifyDebug")) {
                isMinifyEnabled = true
                isShrinkResources = true
                proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            }
        }
        release {
            buildConfigField("String", "ADMOB_APP_ID", buildConfigString(admobAppId()))
            buildConfigField("String", "POSTHOG_API_KEY", buildConfigString(localProp("posthog.apiKey")))
            buildConfigField("String", "POSTHOG_DEBUG_HOST", buildConfigString(""))
            buildConfigField("String", "DEBUG_ADMIN_TOKEN", buildConfigString(""))
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (releaseSigning() != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material.icons.extended)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.okhttp)
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)
    implementation(libs.androidx.core)
    implementation(libs.androidx.browser)
    implementation(libs.androidx.camera.core)
    implementation(libs.androidx.camera.camera2)
    implementation(libs.androidx.camera.lifecycle)
    implementation(libs.androidx.camera.view)
    implementation(libs.androidx.camera.mlkit.vision)
    implementation(libs.mlkit.barcode.scanning)
    implementation(libs.mlkit.text.recognition)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.posthog.android)
    implementation(libs.play.review.ktx)
    implementation(libs.play.billing.ktx)
    implementation(libs.ads.mobile.sdk)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.kotlinx.coroutines.test)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}

// リリースのビルドで admob.appId が空なら、警告を1行出す(失敗はさせない。デバッグだけのビルドでは出さない)。
gradle.taskGraph.whenReady {
    val releaseRequested = allTasks.any { it.project == project && it.name in setOf("assembleRelease", "bundleRelease") }
    if (releaseRequested && admobAppId().isEmpty()) {
        logger.warn("warning: admob.appId が未設定です。このリリースビルドは AdMob の広告を出しません。")
    }
    // ストア用(bundleRelease)は、ID・鍵が欠けたまま出荷しないよう止める。assembleRelease は止めない。
    if (allTasks.any { it.project == project && it.name == "bundleRelease" }) {
        val problems = storeBuildProblems()
        if (problems.isNotEmpty()) {
            throw GradleException(
                "ストア用のビルド(bundleRelease)を中止しました。android/local.properties を確認してください:\n" +
                    problems.joinToString("\n") { "・$it" } +
                    "\n手順は docs/android-release-guide.md の「2. ビルドの準備」を参照。",
            )
        }
    }
}
