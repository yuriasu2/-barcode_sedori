package jp.sellira.sellerlens.analytics

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class AnalyticsImportRuleTest {
    /** PostHog SDK を触ってよいのは Analytics.kt だけ(差し替え・撤去を1ファイルで済ませ、送る値をイベント型に閉じるため)。 */
    @Test
    fun onlyAnalyticsFileImportsPostHog() {
        // 単体テストの作業フォルダは android/app。
        val root = File("src/main/kotlin")
        assertTrue("ソースの場所が見つからない: ${root.absolutePath}", root.isDirectory)
        val offenders = root.walkTopDown()
            .filter { it.isFile && it.extension == "kt" }
            .filter { it.readText().contains("com.posthog") }
            .map { it.relativeTo(root).invariantSeparatorsPath }
            .toList()
        assertEquals(listOf("jp/sellira/sellerlens/analytics/Analytics.kt"), offenders)
    }
}
