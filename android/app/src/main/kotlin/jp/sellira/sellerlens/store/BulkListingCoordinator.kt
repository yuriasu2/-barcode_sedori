package jp.sellira.sellerlens.store

import java.time.ZoneId
import java.util.concurrent.atomic.AtomicBoolean
import jp.sellira.sellerlens.analytics.Analytics
import jp.sellira.sellerlens.analytics.AnalyticsEvent
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.ListingErrorText
import jp.sellira.sellerlens.models.DangerousGoodsDeclaration
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ListingSubmissionRequest
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.models.SkuGenerator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch

/**
 * 仕入れリストの項目を 1 件ずつ順に Amazon へ出品する(iOS の BulkListingViewModel に当たる)。
 * 実行はアプリ全体の [scope] で行い、画面の切り替えや作り直しで止まらない。入口はメインスレッドから呼ぶ。
 *
 * 二重出品を避けるための決まり:
 * - 自動で作った SKU は、出品の要求を出す前に項目へ保存する(保存できなければその件は出品しない)。やり直しても同じ SKU で送る。
 * - 出品済みの項目は飛ばす。受理されたら [PurchaseListStore.markListed]。
 * - 通信の失敗・認証の失敗([ListingErrorText.abortsRun])が出たら、そこで止めて残りは実行しない。
 *
 * ASIN・SKU・商品名・価格・失敗の理由は、ログ・計測・例外の文言に出さない(結果の画面にだけ出す)。
 */
class BulkListingCoordinator(
    private val scope: CoroutineScope,
    private val purchaseList: PurchaseListStore,
    private val listingSettings: ListingSettingsStore,
    private val settings: SettingsStore,
    private val isPro: () -> Boolean,
    private val api: ApiClient,
    private val analytics: Analytics,
    private val review: ReviewPromptController,
    private val nowMs: () -> Long = System::currentTimeMillis,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    data class Progress(val current: Int, val total: Int)

    data class Failure(val title: String, val reason: String) {
        override fun toString(): String = "BulkListingCoordinator.Failure(redacted)"
    }

    data class Result(val successCount: Int, val failures: List<Failure>, val notRunCount: Int, val aborted: Boolean) {
        /** 失敗 0 かつ 中断でない かつ 成功 1 以上。 */
        val isFullSuccess: Boolean get() = failures.isEmpty() && !aborted && successCount >= 1

        val title: String get() = if (aborted) "出品を中断しました" else "出品が完了しました"

        val summaryText: String
            get() = buildString {
                append("成功${successCount}件・失敗${failures.size}件")
                if (aborted && notRunCount >= 1) append("\n通信または認証のエラーのため、残り${notRunCount}件は実行していません。")
                if (failures.isNotEmpty()) {
                    append("\n")
                    failures.forEach { append("\n").append(it.title).append(": ").append(it.reason) }
                }
            }

        override fun toString(): String = "BulkListingCoordinator.Result(redacted)"
    }

    private sealed interface Outcome {
        data object Skipped : Outcome
        data object Success : Outcome
        class Failed(val failure: Failure) : Outcome
        class Aborted(val failure: Failure) : Outcome
    }

    private val _progress = MutableStateFlow<Progress?>(null)

    /** 実行中だけ非 null。 */
    val progress: StateFlow<Progress?> = _progress.asStateFlow()

    private val _result = MutableStateFlow<Result?>(null)

    /** 終わってから利用者が閉じるまで非 null。 */
    val result: StateFlow<Result?> = _result.asStateFlow()

    private val running = AtomicBoolean(false)

    /** Pro かつ 出品できる状態 かつ 実行中でない かつ 結果を表示中でない。 */
    val canStart: Boolean
        get() = isPro() && settings.isListingReady && !running.get() && _result.value == null

    /** 渡した順に処理する。始められなければ false(同じ ID の重複は 1 回にする)。 */
    fun start(itemIds: List<String>): Boolean {
        val ids = itemIds.distinct()
        if (ids.isEmpty()) return false
        if (!isPro() || !settings.isListingReady) return false
        if (_result.value != null) return false
        if (!running.compareAndSet(false, true)) return false
        scope.launch {
            try {
                run(ids)
            } finally {
                _progress.value = null
                running.set(false)
            }
        }
        return true
    }

    /** 結果を閉じる。全件成功なら回数の記録と計測を行い true(呼び出し側がしばらく後にレビュー依頼を試す)。 */
    fun acknowledgeResult(): Boolean {
        val shown = _result.getAndUpdate { null } ?: return false
        if (!shown.isFullSuccess) return false
        review.recordBulkListingSuccess()
        analytics.capture(AnalyticsEvent.BulkListingSucceeded(shown.successCount))
        return true
    }

    private suspend fun run(ids: List<String>) {
        val failures = ArrayList<Failure>()
        var successCount = 0
        var notRunCount = 0
        var aborted = false
        val sentSkus = HashSet<String>()
        for ((index, id) in ids.withIndex()) {
            _progress.value = Progress(index + 1, ids.size)
            val sending = BooleanArray(1)
            val outcome = try {
                process(id, sentSkus, sending)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // 想定外の例外。文言は出さない(値が入りうる)。その件を失敗にして中断し、ここまでの結果を残す。
                // 出品の POST を始めたあとなら、届いている可能性があるので「失敗」と言い切らない。
                Outcome.Aborted(Failure(titleOf(id), if (sending[0]) UNEXPECTED_AFTER_SEND else UNEXPECTED))
            }
            when (outcome) {
                Outcome.Skipped -> Unit
                Outcome.Success -> successCount++
                is Outcome.Failed -> failures += outcome.failure
                is Outcome.Aborted -> {
                    failures += outcome.failure
                    aborted = true
                    notRunCount = ids.drop(index + 1).count { remaining ->
                        purchaseList.items.value.firstOrNull { it.id == remaining }?.isListed == false
                    }
                    break
                }
            }
        }
        _progress.value = null
        _result.value = Result(successCount, failures, notRunCount, aborted)
    }

    /** [sending] は、出品の POST を始める直前に true にする(そのあとの想定外の例外は「出品できたか不明」として扱うため)。 */
    private suspend fun process(id: String, sentSkus: MutableSet<String>, sending: BooleanArray): Outcome {
        // 0. 一覧に無い・出品済みは黙って飛ばす。
        val item = purchaseList.items.value.firstOrNull { it.id == id } ?: return Outcome.Skipped
        if (item.isListed) return Outcome.Skipped
        // 1.
        val title = item.title?.takeIf { it.isNotBlank() } ?: item.asin
        val condition = item.condition ?: ListingConditionType.USED_GOOD

        // 1.5 FBA で電池・危険物ありは、アプリから出品できない。サーバーを呼ばず、SKU も記録せずに失敗にする
        //     (通信の前に置くので、出品制限の問い合わせも省ける)。
        val isFba = item.useFba ?: listingSettings.useFbaDefault.value
        val dangerousGoods = if (isFba) item.dangerousGoods else null
        if (dangerousGoods != null && dangerousGoods.hasDangerousGoods) {
            return fail(title, DangerousGoodsDeclaration.UNSUPPORTED_MESSAGE)
        }
        // 2. 出品制限の確認
        val restrictions = try {
            api.listingRestrictions(item.asin, condition)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = ListingErrorText.message(e, false)
            return if (ListingErrorText.abortsRun(e)) {
                Outcome.Aborted(Failure(title, reason))
            } else {
                Outcome.Failed(Failure(title, "出品制限チェックに失敗しました: $reason"))
            }
        }
        // 3.
        if (restrictions.restricted) {
            val reason = restrictions.message?.takeIf { it.isNotEmpty() }?.take(MAX_SERVER_MESSAGE) ?: "出品制限があります。"
            return fail(title, reason)
        }
        // 4.
        val price = item.price
        if (price == null || price <= 0) {
            return fail(title, "価格が未設定です。商品をタップして仕入れフォームで設定してください。")
        }
        // 5.
        val sku = SkuGenerator.forItem(listingSettings.skuFormat.value, item, zone)
        if (sku.isEmpty()) return fail(title, "SKUが未設定です。商品をタップして仕入れフォームで設定してください。")
        if (!SkuGenerator.isValidForListing(sku)) {
            return fail(title, "SKUに使えない文字があるか、40文字を超えています。商品をタップして仕入れフォームで直してください。")
        }
        // 6.
        if (listingSettings.preventDuplicateSku.value) {
            if (sku in sentSkus) return fail(title, "SKUが重複しています(同時に出品する他の商品と同じSKU)")
            if (purchaseList.items.value.any { it.id != id && it.isListed && it.listedSku == sku }) {
                return fail(title, "SKUが重複しています(出品済みの商品と同じSKU)")
            }
            if (purchaseList.items.value.any { it.id != id && !it.isListed && it.unconfirmedSubmitSku == sku }) {
                return fail(title, "SKUが重複しています(出品結果が未確認の商品と同じSKU)")
            }
        }
        // 前回の結果が未確認の SKU と違う SKU では出さない(前回のが Amazon に載っていると二重出品になる。印も消さない)。
        val previous = item.unconfirmedSubmitSku
        if (!previous.isNullOrEmpty() && previous != sku) {
            return fail(title, "前回の出品結果を確認できていません。SKUを前回の値に戻してから、もう一度出品してください。")
        }
        // 7. 送る前に、SKU と「出品結果未確認」の印を保存する(保存できなければ送らない)。
        //    自動で作った SKU を保存しないと、やり直しで別の SKU になり二重出品になりうる。
        //    印が無いと、結果が分からないまま SKU が変わる(数量を変えるなど)ことに気づけない。
        val saved = purchaseList.update(id) { current ->
            when {
                !current.unconfirmedSubmitSku.isNullOrEmpty() && current.unconfirmedSubmitSku != sku -> current
                current.sku?.isBlank() != false -> current.copy(sku = sku, unconfirmedSubmitSku = sku)
                current.sku.trim() == sku -> current.copy(unconfirmedSubmitSku = sku)
                else -> current
            }
        }
        if (!saved) {
            if (purchaseList.items.value.none { it.id == id }) return Outcome.Skipped
            return fail(title, "SKUを端末に保存できませんでした。端末の空き容量を確認して、もう一度お試しください。")
        }
        // 保存のあと、項目を読み直す。その間に別の操作で SKU が変わっていたら、送らない。
        val latest = purchaseList.items.value.firstOrNull { it.id == id } ?: return Outcome.Skipped
        if (latest.sku?.trim() != sku || latest.unconfirmedSubmitSku != sku) return fail(title, "商品の内容が変更されました。もう一度出品してください。")
        sentSkus += sku

        // 8. 出品
        val request = ListingSubmissionRequest(
            asin = item.asin,
            sku = sku,
            conditionType = condition.wire,
            price = price,
            quantity = item.quantity ?: 1,
            conditionNote = item.conditionNote ?: listingSettings.template(condition),
            fulfillmentChannel = if (isFba) "AMAZON_JP" else "DEFAULT",
            dangerousGoods = dangerousGoods,
        )
        sending[0] = true
        val response = try {
            api.submitListing(request)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // 届いていないと言える失敗なら印を消す。届いたかもしれないなら残す(消す保存の失敗は結果を変えない)。
            if (!ListingErrorText.submissionMayHaveReached(e)) purchaseList.update(id) { it.copy(unconfirmedSubmitSku = null) }
            val failure = Failure(title, ListingErrorText.message(e, true))
            return if (ListingErrorText.abortsRun(e)) Outcome.Aborted(failure) else Outcome.Failed(failure)
        }
        // 9. / 10.
        if (!response.isAccepted) {
            // 受理されなかったと分かる(INVALID)ときだけ印を消す。そうでなければ残す。
            if (response.status?.uppercase() == "INVALID") purchaseList.update(id) { it.copy(unconfirmedSubmitSku = null) }
            return fail(title, response.issuesText)
        }
        return if (purchaseList.markListed(id, sku, nowMs())) {
            Outcome.Success
        } else {
            fail(title, "出品は受理されましたが、端末への保存に失敗しました。")
        }
    }

    private fun titleOf(id: String): String {
        val item = purchaseList.items.value.firstOrNull { it.id == id } ?: return "商品"
        return item.title?.takeIf { it.isNotBlank() } ?: item.asin
    }

    private fun fail(title: String, reason: String): Outcome = Outcome.Failed(Failure(title, reason))

    private companion object {
        const val MAX_SERVER_MESSAGE = 200
        const val UNEXPECTED = "予期しないエラーが発生しました。"
        const val UNEXPECTED_AFTER_SEND =
            "予期しないエラーが発生しました。出品できたか確認できていません。時間を空けてもう一度出品してください(同じSKUなら二重には出品されません)。"
    }
}
