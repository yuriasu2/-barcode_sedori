package jp.sellira.sellerlens.api

/**
 * リクエストに付ける課金認証ヘッダー(Authorization、X-Billing-Session)を返す。
 * [force] が真のときは、保存済みのセッションを捨てて取り直す(401 の再送時に使う)。
 * 段階3で本物に差し替える。
 */
fun interface BillingAuthorizer {
    suspend fun authorization(force: Boolean): Map<String, String>
}

/** 課金認証をまだ持たない段階用。ヘッダーを付けない。 */
object NoBillingAuthorizer : BillingAuthorizer {
    override suspend fun authorization(force: Boolean): Map<String, String> = emptyMap()
}
