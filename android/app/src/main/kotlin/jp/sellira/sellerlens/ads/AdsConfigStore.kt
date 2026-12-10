package jp.sellira.sellerlens.ads

import jp.sellira.sellerlens.api.apiJson
import jp.sellira.sellerlens.models.AdSlot
import jp.sellira.sellerlens.models.AdsResponse
import jp.sellira.sellerlens.models.CustomAdSlot
import jp.sellira.sellerlens.store.KeyValueStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 広告の配信設定(GET /api/ads)の取得・保存と、自社広告の表示・クリックの計測。iOS の AdsConfigStore と同じ。
 * 起動時に保存してある設定を即反映し、裏で取得して置き換える。取得に失敗したら反映済みの内容を保つ。
 */
class AdsConfigStore(
    private val fetch: suspend () -> AdsResponse,
    private val sendEvent: suspend (slot: String, adId: String, kind: String) -> Unit,
    private val prefs: KeyValueStore,
    private val scope: CoroutineScope,
) {
    private val _slots = MutableStateFlow<Map<String, AdSlot>>(emptyMap())

    /** null の枠を除いた、枠ID → 設定。 */
    val slots: StateFlow<Map<String, AdSlot>> = _slots

    private val _affiliates = MutableStateFlow<Map<String, String>>(emptyMap())
    val affiliates: StateFlow<Map<String, String>> = _affiliates

    private val started = AtomicBoolean(false)

    // 複数のタブから同時に呼ばれても二重に送らないよう、add の結果で判定する。
    private val sentImpressionAdIds: MutableSet<String> = ConcurrentHashMap.newKeySet()

    /** 1回だけ: 保存してある設定を即反映 → 裏で取得。2回目以降は何もしない。 */
    fun start() {
        if (!started.compareAndSet(false, true)) return
        loadCache()?.let(::apply)
        scope.launch { refresh() }
    }

    /** 取得して置き換え、保存する。失敗(通信・読み取り)なら何も変えない。 */
    suspend fun refresh() {
        val response = try {
            fetch()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            return
        }
        apply(response)
        runCatching { prefs.put(KEY_CACHE, apiJson.encodeToString(AdsResponse.serializer(), response)) }
    }

    /** 同じ adId は1プロセスで1回だけ送る。送信は投げっぱなし。 */
    fun reportImpression(slotId: String, adId: String) {
        if (!sentImpressionAdIds.add(adId)) return
        send(slotId, adId, "impression")
    }

    /** 毎回送る。 */
    fun reportClick(slotId: String, adId: String) = send(slotId, adId, "click")

    private fun send(slotId: String, adId: String, kind: String) {
        scope.launch {
            try {
                sendEvent(slotId, adId, kind)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 失敗は無視する(再送しない)。
            }
        }
    }

    private fun apply(response: AdsResponse) {
        _slots.value = response.slots.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
        _affiliates.value = response.affiliates
    }

    private fun loadCache(): AdsResponse? {
        val raw = prefs.getString(KEY_CACHE) ?: return null
        return runCatching { apiJson.decodeFromString(AdsResponse.serializer(), raw) }.getOrNull()
    }

    companion object {
        /** 全広告の元栓(iOS の AdsConfig.enabled)。 */
        const val ENABLED = true

        private const val KEY_CACHE = "ads.configCache"

        /** 出してよい枠だけ返す。サーバーの audience は見ない(Pro は一律で出さない)。 */
        fun visibleSlot(slots: Map<String, AdSlot>, slotId: String, isPro: Boolean): AdSlot? =
            if (ENABLED && !isPro) slots[slotId] else null

        /** 幅・高さの許容範囲(dp)。範囲外の広告は出さず、計測も送らない。 */
        const val MIN_SIZE = 1.0
        const val MAX_SIZE = 1000.0

        /** 画像が http / https の URL で、幅・高さが有限で 1〜1000 に収まるか。キャッシュ由来でも同じ検証を通す。 */
        fun isRenderable(custom: CustomAdSlot): Boolean =
            isHttpUrl(custom.imageUrl) && isSane(custom.width) && isSane(custom.height)

        private fun isSane(v: Double) = v.isFinite() && v in MIN_SIZE..MAX_SIZE

        /** スキームが http / https(大文字小文字を問わない)で、`://` の後ろにホストがあり、空白・制御文字が無いか。 */
        fun isHttpUrl(url: String): Boolean {
            if (url.any { it.isWhitespace() || it.isISOControl() }) return false
            val rest = when {
                url.startsWith("https://", ignoreCase = true) -> url.substring(8)
                url.startsWith("http://", ignoreCase = true) -> url.substring(7)
                else -> return false
            }
            return rest.takeWhile { it != '/' && it != '?' && it != '#' }.isNotEmpty()
        }
    }
}
