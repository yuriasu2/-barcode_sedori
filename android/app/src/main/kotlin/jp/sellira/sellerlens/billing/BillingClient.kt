package jp.sellira.sellerlens.billing

import jp.sellira.sellerlens.api.BillingAuthorizer
import jp.sellira.sellerlens.api.apiJson
import jp.sellira.sellerlens.store.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable

/** Google Play への購入の問い合わせ結果。 */
sealed interface PurchaseLookup {
    data class Found(val purchaseToken: String) : PurchaseLookup {
        override fun toString(): String = "Found(redacted)"
    }

    /** 承認待ちの購入だけがある。 */
    data object PendingOnly : PurchaseLookup

    /** 問い合わせは成功し、購入が無い。 */
    data object None : PurchaseLookup

    /** Play に問い合わせられなかった。 */
    data object Unavailable : PurchaseLookup
}

/** やり直せる失敗。[diagnostic] はクラス名・パス・ステータス・許可リストのコードだけ。 */
class BillingPending(val diagnostic: String?) : Exception() {
    fun userMessage(isDebug: Boolean): String =
        if (isDebug && diagnostic != null) BillingMessages.PENDING_SYNC + "\n検証情報: " + diagnostic
        else BillingMessages.PENDING_SYNC
}

/** 審査用コードの入力の結果。 */
enum class RedeemResult { SUCCESS, INVALID, BUSY, FAILED }

interface ProVerifier {
    /** サーバーが最後に返した pro(今の Pro の状態)。 */
    val isPro: Boolean

    /**
     * 購入の開始(購入ボタン)でだけ呼ぶ。保存できない端末で購入を始められなくならないよう、保存では鍵の作り直しを許す。
     * 失敗は [BillingPending]。
     */
    suspend fun appAccountToken(): String

    /**
     * サーバーが返した pro。やり直せる失敗は [BillingPending]。
     * [userInitiated] が true(アプリ内の購入フローの結果の検証・購入の復元)のときだけ、資格の保存で鍵の作り直しを許す。
     * Play からの購入更新の通知・起動時・復帰時の自動の同期は false(裏の保存で保存先を全消去しないため)。
     */
    suspend fun synchronize(purchaseToken: String, userInitiated: Boolean = false): Boolean

    /** 有効な購入が無いと分かったとき。 */
    suspend fun markNotPro()
}

/** 端末に保存する資格。値は秘密なので toString に出さない。 */
@Serializable
private data class Credentials(
    val session: String,
    val appAccountToken: String,
    val accessToken: String? = null,
    val refreshToken: String? = null,
    val expiresAt: Long = 0,
    val pro: Boolean = false,
    /** 今の Pro がコードによるもの(Google Play の購入が無くても続く)。true なら [pro] も true。 */
    val viaCode: Boolean = false,
) {
    override fun toString(): String = "Credentials(redacted)"
}

/**
 * Pro の資格をサーバーとやり取りして保存し、API 用ヘッダーを作る。
 * Pro かどうかはサーバーが最後に返した pro だけで決める(Play の購入情報では決めない)。
 * コードで得た Pro([viaCode])は、購入が無い・購入が有効でないという結果では消さない。
 */
class BillingClient(
    private val api: BillingApi,
    private val secure: SecureStore,
    private val serverUrl: () -> String,
    private val purchases: suspend () -> PurchaseLookup,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val elapsedMs: () -> Long = { android.os.SystemClock.elapsedRealtime() },
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : BillingAuthorizer, ProVerifier {
    private val mutex = Mutex()

    // 起動直後から Pro の表示にするため、生成時に保存値を同期で読む(SettingsStore と同じ)。
    private val initial = loadNow()
    private val _pro = MutableStateFlow(initial?.pro ?: false)
    private val _viaCode = MutableStateFlow(initial?.viaCode ?: false)

    /** サーバーが最後に返した pro。起動時は保存してあった値。 */
    val pro: StateFlow<Boolean> = _pro.asStateFlow()

    /** 今の Pro がコードによるものか。起動時は保存してあった値。 */
    val viaCode: StateFlow<Boolean> = _viaCode.asStateFlow()

    /** このプロセスで資格を受け取った時刻(elapsedMs)。端末時計が進んでいても再取得を繰り返さないために使う。 */
    private var receivedAtElapsed: Long? = null

    // ---- ProVerifier ----

    override val isPro: Boolean get() = _pro.value

    // 呼び出し元は購入の開始(PurchaseCoordinator.purchaseLocked)だけ。利用者の操作なので作り直しを許す。
    override suspend fun appAccountToken(): String =
        mutex.withLock { ensureSession(recreateOnDeadKey = true).appAccountToken }

    override suspend fun synchronize(purchaseToken: String, userInitiated: Boolean): Boolean =
        mutex.withLock { synchronizeLocked(purchaseToken, userInitiated) }

    override suspend fun markNotPro() {
        mutex.withLock {
            // 読み込みは1回だけ: 読み直すと、読めなかった直後にコードの資格を消すことがある。
            val cred = load()
            // コードの資格は残し、表示を保存に合わせる(一時的に読めず非 Pro に落ちた表示を戻すため)。
            if (cred?.viaCode == true) publish(cred.pro, true) else dropGrant(cred)
        }
    }

    // ---- 審査用コード ----

    /** コードで Pro にする。キャンセルのほかは例外を投げない。 */
    suspend fun redeemCode(code: String): RedeemResult = try {
        mutex.withLock { redeemLocked(code) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: BillingApiError) {
        when {
            e is BillingApiError.Http && e.status == 400 && e.code == "invalid_code" -> RedeemResult.INVALID
            e is BillingApiError.Http && e.status == 429 -> RedeemResult.BUSY
            else -> RedeemResult.FAILED
        }
    } catch (_: Exception) {
        RedeemResult.FAILED
    }

    // ---- BillingAuthorizer ----

    override suspend fun authorization(force: Boolean): Map<String, String> = mutex.withLock {
        val cred = load() ?: return@withLock emptyMap()
        if (cred.accessToken == null && cred.refreshToken == null) return@withLock emptyMap()

        if (!force && cred.accessToken != null && isUsable(cred)) return@withLock headers(cred)

        // 更新が 401 だったとき true。取り直して Pro になれなかった道のすべてで、抜ける前に非 Pro にする。
        var invalidated = false
        var recovered = false
        try {
            val refreshToken = cred.refreshToken
            if (refreshToken != null) {
                try {
                    val reply = api.refresh(cred.session, refreshToken)
                    val saved = withGrant(cred, reply)
                    storeGrant(saved, recreateOnDeadKey = false)
                    return@withLock headers(saved)
                } catch (e: BillingApiError) {
                    when {
                        e is BillingApiError.Http && e.status == 400 && e.code == "purchase_not_found" -> dropGrant(cred)
                        e is BillingApiError.Http && e.status == 401 -> {
                            // pro はまだ変えない: 取り直しが成功すれば一瞬も無料扱いにしない。
                            clearAll()
                            invalidated = true
                        }
                        else -> throw BillingPending(diagnostic(e))
                    }
                }
            }

            // 資格を取り直す: Play に購入を問い合わせ、見つかれば1回だけ検証する。
            val lookup = try {
                purchases()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                PurchaseLookup.Unavailable
            }
            if (lookup is PurchaseLookup.Found) {
                try {
                    synchronizeLocked(lookup.purchaseToken, userInitiated = false)
                } catch (_: BillingPending) {
                    return@withLock emptyMap()
                }
                val after = load()
                val result = if (after != null) headers(after) else emptyMap()
                recovered = result.isNotEmpty()
                return@withLock result
            }
            emptyMap()
        } finally {
            if (invalidated && !recovered) markLostPro()
        }
    }

    // ---- 内部(Mutex を取った状態で呼ぶ) ----

    private suspend fun synchronizeLocked(purchaseToken: String, userInitiated: Boolean): Boolean {
        val cred = ensureSession(userInitiated)
        val reply = try {
            api.verifyGoogle(cred.session, purchaseToken)
        } catch (e: BillingApiError) {
            when {
                isRejectedPurchase(e) -> {
                    if (!cred.viaCode) dropGrant(cred)
                    return false
                }
                e is BillingApiError.Http && e.status == 401 -> return retryAfterUnauthorized(purchaseToken, e, userInitiated)
                else -> throw BillingPending(diagnostic(e))
            }
        }
        if (cred.viaCode && !reply.pro) return false
        storeGrant(purchaseGrant(cred, reply), userInitiated)
        return reply.pro
    }

    /** 401 のやり直しは1回だけ。401 のあと資格を受け取れずに抜ける道は、中断を含めすべて非 Pro にする。 */
    private suspend fun redeemLocked(code: String): RedeemResult {
        var invalidated = false
        var granted = false
        try {
            var cred = loadOrCreateSession(recreateOnDeadKey = true)
            val reply = try {
                api.redeemCode(cred.session, code)
            } catch (e: BillingApiError) {
                if (!(e is BillingApiError.Http && e.status == 401)) throw e
                clearAll()
                invalidated = true
                cred = loadOrCreateSession(recreateOnDeadKey = true)
                api.redeemCode(cred.session, code)
            }
            // 利用証の無い Pro は保存しない(更新できず、コードを無効にしても消えなくなる)。
            if (!reply.pro || reply.accessToken == null) return RedeemResult.FAILED
            storeGrant(withGrant(cred, reply).copy(viaCode = true), recreateOnDeadKey = true)
            granted = true
            return RedeemResult.SUCCESS
        } finally {
            if (invalidated && !granted) markLostPro()
        }
    }

    /**
     * verify が 401 のとき: 保存を消し、新しいセッションで1回だけやり直す。pro はやり直しが失敗するまで変えない
     * (成功する場合に、一瞬だけ無料扱いになって広告 SDK が動くのを避ける)。やり直しの失敗は 401 を含めどれも非 Pro にして [BillingPending]。
     */
    private suspend fun retryAfterUnauthorized(purchaseToken: String, first: BillingApiError, userInitiated: Boolean): Boolean {
        clearAll()
        try {
            val cred = ensureSession(userInitiated)
            val reply = try {
                api.verifyGoogle(cred.session, purchaseToken)
            } catch (e: BillingApiError) {
                if (isRejectedPurchase(e)) {
                    dropGrant(cred)
                    return false
                }
                throw BillingPending(diagnostic(e))
            }
            storeGrant(purchaseGrant(cred, reply), userInitiated)
            return reply.pro
        } catch (e: BillingPending) {
            clearAll()
            markLostPro()
            throw e
        } catch (e: CancellationException) {
            // 中断は状態を変えない(保存は消してあるので、次の確認で取り直す)。
            throw e
        } catch (_: Exception) {
            clearAll()
            markLostPro()
            throw BillingPending(diagnostic(first))
        }
    }

    private fun isRejectedPurchase(e: BillingApiError): Boolean =
        e is BillingApiError.Http && e.status == 400 && (e.code == "invalid_purchase" || e.code == "purchase_not_found")

    private fun markLostPro() {
        receivedAtElapsed = null
        publish(pro = false, viaCode = false)
    }

    /** 2つの状態は必ずここで一緒に変える。順序は、途中でも「viaCode なら pro」が崩れないように。 */
    private fun publish(pro: Boolean, viaCode: Boolean) {
        if (!viaCode) _viaCode.value = false
        _pro.value = pro
        _viaCode.value = viaCode
    }

    /**
     * サーバーの応答を資格に反映する。accessToken が無い(非 Pro)ときは refreshToken も残さない。
     * 残すと以後の authorization が毎回 refresh まで進み、障害時に無料の API まで失敗するため。
     */
    private fun withGrant(cred: Credentials, reply: GrantReply): Credentials =
        if (reply.accessToken == null) {
            cred.copy(accessToken = null, refreshToken = null, expiresAt = 0, pro = reply.pro, viaCode = cred.viaCode && reply.pro)
        } else {
            cred.copy(
                accessToken = reply.accessToken, refreshToken = reply.refreshToken,
                expiresAt = reply.expiresAt, pro = reply.pro, viaCode = cred.viaCode && reply.pro,
            )
        }

    /** 購入の確認で受け取った資格。コードによる Pro は購入のものに置き換わる。 */
    private fun purchaseGrant(cred: Credentials, reply: GrantReply): Credentials =
        withGrant(cred, reply).copy(viaCode = false)

    /** 購入の経路用の [loadOrCreateSession]。作成の失敗は [BillingPending]。 */
    private suspend fun ensureSession(recreateOnDeadKey: Boolean): Credentials = try {
        loadOrCreateSession(recreateOnDeadKey)
    } catch (e: BillingApiError) {
        throw BillingPending(diagnostic(e))
    }

    /** 保存済みのセッションを返す。無ければ作って保存する。作成の失敗は [BillingApiError] のまま投げる。 */
    private suspend fun loadOrCreateSession(recreateOnDeadKey: Boolean): Credentials {
        load()?.let { return it }
        val reply = api.createSession()
        val cred = Credentials(session = reply.session, appAccountToken = reply.appAccountToken)
        if (!save(cred, recreateOnDeadKey)) throw BillingPending("保存エラー")
        return cred
    }

    /** サーバーから受け取った資格を保存して pro を更新する。保存できなければ何も変えず [BillingPending]。 */
    private suspend fun storeGrant(cred: Credentials, recreateOnDeadKey: Boolean) {
        if (!save(cred, recreateOnDeadKey)) throw BillingPending("保存エラー")
        receivedAtElapsed = elapsedMs()
        publish(cred.pro, cred.viaCode)
    }

    /** 資格のトークンを消して非 Pro にする。session と appAccountToken は残す。 */
    private suspend fun dropGrant(cred: Credentials?) {
        markLostPro()
        if (cred == null) return
        val dropped = cred.copy(accessToken = null, refreshToken = null, expiresAt = 0, pro = false, viaCode = false)
        // 書けないときは保存を丸ごと消す: 古いトークンが残ると再起動後に Pro へ戻るため、非 Pro 側へ倒す(セッションは作り直せる)。
        if (!save(dropped)) clearAll()
    }

    private suspend fun clearAll() {
        receivedAtElapsed = null
        withContext(io) { secure.delete(key()) }
    }

    private fun isUsable(cred: Credentials): Boolean {
        if (cred.expiresAt > nowMs() + EXPIRY_MARGIN_MS) return true
        val received = receivedAtElapsed ?: return false
        return elapsedMs() - received < FRESH_WINDOW_MS
    }

    private fun headers(cred: Credentials): Map<String, String> {
        val access = cred.accessToken ?: return emptyMap()
        return mapOf("Authorization" to "Bearer $access", "X-Billing-Session" to cred.session)
    }

    private fun diagnostic(e: BillingApiError): String = when (e) {
        is BillingApiError.Network -> "通信エラー " + e.kind
        is BillingApiError.Http -> "${e.path} HTTP ${e.status}" + (e.code?.let { " / $it" } ?: "")
    }

    private fun key(): String = KEY_PREFIX + serverUrl()

    private fun loadNow(): Credentials? {
        val raw = secure.get(key()) ?: return null
        return try {
            apiJson.decodeFromString(Credentials.serializer(), raw)
        } catch (_: Exception) {
            null
        }
    }

    private suspend fun load(): Credentials? = withContext(io) { loadNow() }

    /**
     * [recreateOnDeadKey] は、購入・復元など利用者の操作から来た保存だけ true(保存できない端末で購入しても
     * サーバーは承認済みなのに Pro にならない、を避けるため)。作り直しで消える連携・Keepa キーのメモリは、ここでは合わせない:
     * 鍵が本当に壊れた端末では、起動時に既にそれらが読めず、メモリは「再連携が必要」側になっているため。
     */
    private suspend fun save(cred: Credentials, recreateOnDeadKey: Boolean = false): Boolean = withContext(io) {
        secure.set(key(), apiJson.encodeToString(Credentials.serializer(), cred), recreateOnDeadKey)
    }

    private companion object {
        const val KEY_PREFIX = "billing.credentials.v1."
        const val EXPIRY_MARGIN_MS = 30_000L
        const val FRESH_WINDOW_MS = 60_000L
    }
}
