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
    file.inputStream().use { props.load(it) }
    return props.getProperty(name, "").trim()
}

// BuildConfig の文字列定数として書ける形にする(" と \ と改行を壊さない)。
fun buildConfigString(value: String): String =
    "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r") + "\""

// AdMob のアプリ ID。local.properties の admob.appId。デバッグ版だけ、空なら Google 公式のテスト用アプリ ID。
// リリース版は空のまま(未設定のリリースは AdMob の広告を出さない。本番にテスト用 ID を黙って出荷しない)。
fun admobAppId(): String = localProp("admob.appId")
val ADMOB_TEST_APP_ID = "ca-app-pub-3940256099942544~3347511713"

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
}
