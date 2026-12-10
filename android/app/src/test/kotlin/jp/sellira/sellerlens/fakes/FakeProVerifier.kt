package jp.sellira.sellerlens.fakes

import jp.sellira.sellerlens.billing.BillingPending
import jp.sellira.sellerlens.billing.ProVerifier

/** テスト用。synchronize の結果を順番に返す(尽きたら最後の値を繰り返す)。値は true / false / 例外。 */
class FakeProVerifier(vararg results: Any) : ProVerifier {
    private val queue = results.toMutableList()
    private var last: Any = true
    var accountTokenResult: Any = "account-1"

    var accountTokenCalls = 0
    val synchronizedTokens = mutableListOf<String>()
    var markNotProCalls = 0

    /** BillingClient.pro 相当。synchronize の結果と markNotPro で動く。テストから直接変えてもよい。 */
    override var isPro: Boolean = false

    fun setResults(vararg results: Any) {
        queue.clear()
        queue.addAll(results)
    }

    override suspend fun appAccountToken(): String {
        accountTokenCalls++
        val r = accountTokenResult
        if (r is BillingPending) throw r
        return r as String
    }

    /** synchronize に渡された userInitiated の記録(synchronizedTokens と同じ順)。 */
    val synchronizeUserInitiated = mutableListOf<Boolean>()

    override suspend fun synchronize(purchaseToken: String, userInitiated: Boolean): Boolean {
        synchronizedTokens += purchaseToken
        synchronizeUserInitiated += userInitiated
        val r = if (queue.isNotEmpty()) queue.removeAt(0).also { last = it } else last
        if (r is Throwable) throw r
        isPro = r as Boolean
        return r
    }

    override suspend fun markNotPro() {
        markNotProCalls++
        isPro = false
    }
}
