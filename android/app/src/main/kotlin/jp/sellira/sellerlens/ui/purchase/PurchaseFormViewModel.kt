package jp.sellira.sellerlens.ui.purchase

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.time.ZoneId
import jp.sellira.sellerlens.api.ApiClient
import jp.sellira.sellerlens.api.ApiError
import jp.sellira.sellerlens.api.ListingErrorText
import jp.sellira.sellerlens.models.DangerousGoodsDeclaration
import jp.sellira.sellerlens.models.FeeLine
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ListingMath
import jp.sellira.sellerlens.models.ProfitAlertInput
import jp.sellira.sellerlens.models.PurchaseListItem
import jp.sellira.sellerlens.models.SkuComponent
import jp.sellira.sellerlens.models.SkuGenerator
import jp.sellira.sellerlens.store.EntitlementStore
import jp.sellira.sellerlens.store.ListingSettingsStore
import jp.sellira.sellerlens.store.PurchaseFormRequest
import jp.sellira.sellerlens.store.PurchaseListStore
import jp.sellira.sellerlens.store.SettingsStore
import jp.sellira.sellerlens.store.ShippingKind
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * 「仕入れ内容」フォームの状態と計算(画面は持たない)。iOS の PurchaseFormView の ViewModel と同じ規則。
 * 状態の更新と入口は、メインスレッドから呼ぶ。
 */
class PurchaseFormViewModel(
    request: PurchaseFormRequest,
    private val purchaseList: PurchaseListStore,
    private val listingSettings: ListingSettingsStore,
    private val settings: SettingsStore,
    private val entitlements: EntitlementStore,
    private val api: ApiClient,
    private val zone: ZoneId = ZoneId.systemDefault(),
    private val feeDebounceMs: Long = 500,
) : ViewModel() {

    sealed interface FeesState {
        data object Idle : FeesState
        data object Loading : FeesState
        data class Loaded(val total: Int, val breakdown: List<FeeLine>, val isEstimate: Boolean, val fbaNeedsLink: Boolean) : FeesState
        data class Unavailable(val message: String) : FeesState
    }

    sealed interface RestrictionState {
        data object Hidden : RestrictionState
        data object Checking : RestrictionState
        data object Allowed : RestrictionState
        data class Restricted(val approvalUrl: String?) : RestrictionState
        data object Failed : RestrictionState
    }

    data class UiState(
        val isNew: Boolean,
        /** 見出しの表示用。編集で項目が見つからなければ null。 */
        val item: PurchaseListItem?,
        val priceText: String,
        val purchasePriceText: String,
        val shippingIncome: Int,
        val shippingCost: Int,
        val condition: ListingConditionType,
        val conditionNote: String,
        val sku: String,
        val quantity: Int,
        val useFba: Boolean,
        /** 危険物・電池の申告(FBA のときだけ画面に出す)。"none"/"applicable"、"none"/"required"。 */
        val dgHazmat: String,
        val dgBatteries: String,
        /** カタログの確認が済んでいない・失敗したとき、または注意が要る商品のとき true。 */
        val dgShowsCaution: Boolean,
        val purchaseDate: Long,
        val supplier: String?,
        val supplierOptions: List<String>,
        val memo: String,
        val fees: FeesState,
        val grossProfit: Int?,
        val restriction: RestrictionState,
        val skuWarning: String?,
        /** 前回の出品結果を確認できていない項目の注意(SKUを変えないよう伝える)。それ以外は null。 */
        val skuNotice: String?,
        val canSave: Boolean,
        val isSaving: Boolean,
        val saveFailed: Boolean,
        val isDone: Boolean,
    ) {
        /** FBA で電池・危険物ありのとき、アプリから FBA 出品できない(保存はできる)。 */
        val dgBlocksFbaListing: Boolean
            get() = useFba && DangerousGoodsDeclaration(dgHazmat, dgBatteries).hasDangerousGoods

        /** 値(商品名・価格・SKU・仕入れ先)をログや例外に出さないため伏せる。 */
        override fun toString(): String = "UiState(redacted)"
    }

    private val isNew = request is PurchaseFormRequest.New
    private val source: PurchaseListItem? = when (request) {
        is PurchaseFormRequest.New -> request.draft
        is PurchaseFormRequest.Edit -> purchaseList.items.value.firstOrNull { it.id == request.itemId }
    }

    private val skuFormat: List<SkuComponent> = listingSettings.skuFormat.value
    private val subtractShipping = listingSettings.subtractShippingFromLowest.value

    /** 新規は「次の枝番」、編集は保存済みの枝番。数量を変えたときの SKU の自動生成に使う。 */
    private val skuSequence: Int =
        if (source == null) 1
        else if (isNew) purchaseList.peekNextSequence(source.addedAt)
        else source.skuSequence ?: 1

    /** 編集を開いた時点の配送料・発送費用(FBA を切に戻したときの戻り先)。 */
    private val openedShippingIncome: Int
    private val openedShippingCost: Int

    /** 編集で開いた項目が、前回の出品結果を確認できていない(SKU を変えると二重に出品されうる)。 */
    private val isUnconfirmed: Boolean = !isNew && source != null && !source.isListed && !source.unconfirmedSubmitSku.isNullOrEmpty()

    /** 出品価格が未保存・未出品の項目の編集。開いたときに価格を自動入力し、手で書き換えるまでは入れ直す。 */
    private val isUnpricedEdit: Boolean = !isNew && source != null && !source.isListed && source.price == null

    /** 上の項目で直近に自動入力した価格の文字列。いまの価格がこれと同じときだけ入れ直す。 */
    private var lastAutoPriceText = ""

    /** 直近に自動で作った SKU。いまの SKU がこれと同じ文字列のときだけ、数量の変更で作り直す。 */
    private var lastAutoSku: String

    private val _uiState: MutableStateFlow<UiState>
    val uiState: StateFlow<UiState>

    private val workJob: Job = SupervisorJob()
    private var debounceJob: Job? = null
    private var feesGeneration = 0
    private var restrictionGeneration = 0
    private var shown = false

    init {
        val incomeDefault = { fba: Boolean -> if (fba) 0 else listingSettings.presets(ShippingKind.INCOME).value.selectedAmount }
        val costDefault = { fba: Boolean -> if (fba) 0 else listingSettings.presets(ShippingKind.COST).value.selectedAmount }
        val initial: UiState
        if (source == null) {
            openedShippingIncome = 0
            openedShippingCost = 0
            lastAutoSku = ""
            initial = UiState(
                isNew = false, item = null, priceText = "", purchasePriceText = "", shippingIncome = 0, shippingCost = 0,
                condition = ListingConditionType.USED_GOOD, conditionNote = "", sku = "", quantity = 1, useFba = false,
                dgHazmat = "none", dgBatteries = "none", dgShowsCaution = false,
                purchaseDate = 0, supplier = null, supplierOptions = emptyList(), memo = "",
                fees = FeesState.Idle, grossProfit = null, restriction = RestrictionState.Hidden,
                skuWarning = null, skuNotice = null, canSave = false, isSaving = false, saveFailed = false, isDone = true,
            )
        } else if (isNew) {
            val condition = listingSettings.lastCondition.value ?: ListingConditionType.USED_VERY_GOOD
            val fba = listingSettings.useFbaDefault.value
            val income = incomeDefault(fba)
            openedShippingIncome = income
            openedShippingCost = costDefault(fba)
            val suppliers = listingSettings.suppliers.value
            val quantity = 1
            val sku = autoSku(quantity)
            lastAutoSku = sku
            val price = ListingMath.autoFillListingPrice(
                source.offersResult, condition, income, subtractShipping, source.landedPrices, source.plainPrices,
            )
            initial = UiState(
                isNew = true, item = source, priceText = price?.toString() ?: "",
                purchasePriceText = listingSettings.lastPurchasePrice?.toString() ?: "",
                shippingIncome = income, shippingCost = openedShippingCost,
                condition = condition, conditionNote = listingSettings.template(condition),
                sku = sku, quantity = quantity, useFba = fba,
                dgHazmat = "none", dgBatteries = "none", dgShowsCaution = false, purchaseDate = source.addedAt,
                supplier = listingSettings.lastSupplier?.takeIf { it in suppliers }, supplierOptions = suppliers, memo = "",
                fees = FeesState.Idle, grossProfit = null, restriction = RestrictionState.Hidden,
                skuWarning = null, skuNotice = null, canSave = false, isSaving = false, saveFailed = false, isDone = false,
            )
        } else {
            val condition = source.condition ?: ListingConditionType.USED_GOOD
            val fba = source.useFba ?: listingSettings.useFbaDefault.value
            openedShippingIncome = source.shippingIncome ?: incomeDefault(fba)
            openedShippingCost = source.shippingCost ?: costDefault(fba)
            lastAutoSku = SkuGenerator.forItem(skuFormat, source.copy(sku = null), zone)
            val suppliers = listingSettings.suppliers.value
            val saved = source.supplier
            if (isUnpricedEdit) {
                lastAutoPriceText = autoFillPrice(condition, fba, openedShippingIncome)?.toString() ?: ""
            }
            initial = UiState(
                isNew = false, item = source, priceText = source.price?.toString() ?: lastAutoPriceText,
                purchasePriceText = source.purchasePrice?.toString() ?: "",
                shippingIncome = openedShippingIncome, shippingCost = openedShippingCost,
                condition = condition, conditionNote = source.conditionNote ?: listingSettings.template(condition),
                sku = SkuGenerator.forItem(skuFormat, source, zone), quantity = source.quantity ?: 1, useFba = fba,
                dgHazmat = source.dangerousGoods.hazmat, dgBatteries = source.dangerousGoods.batteries, dgShowsCaution = false,
                purchaseDate = source.effectivePurchaseDate, supplier = saved,
                supplierOptions = if (saved != null && saved !in suppliers) suppliers + saved else suppliers,
                memo = source.memo ?: "",
                fees = FeesState.Idle, grossProfit = null, restriction = RestrictionState.Hidden,
                skuWarning = null, skuNotice = if (!isUnconfirmed) null else if (source.sku?.trim() == source.unconfirmedSubmitSku) SKU_UNCONFIRMED_NOTICE else restoreNotice(source.unconfirmedSubmitSku.orEmpty()),
                canSave = false, isSaving = false, saveFailed = false, isDone = false,
            )
        }
        _uiState = MutableStateFlow(initial.derived())
        uiState = _uiState.asStateFlow()
    }

    // ---- 入口 ----

    /** 最初の 1 回だけ、出品制限の確認と手数料の取得を始める。 */
    fun onShown() {
        if (shown || source == null) return
        shown = true
        startRestrictionCheck()
        startFeesFetch()
        if (isNew) startDangerousGoodsCheck()
    }

    fun setPriceText(text: String) {
        val sanitized = ProfitAlertInput.sanitize(text)
        if (sanitized == _uiState.value.priceText) return
        change { it.copy(priceText = sanitized) }
        scheduleFeesFetch()
    }

    fun setPurchasePriceText(text: String) = change { it.copy(purchasePriceText = ProfitAlertInput.sanitize(text)) }

    fun setCondition(condition: ListingConditionType) {
        val current = _uiState.value
        if (current.condition == condition) return
        // 説明文は常にテンプレートで上書きする。価格の再計算は新規と、価格が未保存で自動入力のままの編集だけ
        // (保存値や手での入力は守る)。
        val refill = isUnpricedEdit && current.priceText == lastAutoPriceText
        change {
            var next = it.copy(condition = condition, conditionNote = listingSettings.template(condition))
            if (isNew || refill) {
                val price = autoFillPrice(condition, it.useFba, it.shippingIncome)
                next = next.copy(priceText = price?.toString() ?: "")
                if (refill) lastAutoPriceText = next.priceText
            }
            next
        }
        if (isNew || _uiState.value.priceText != current.priceText) scheduleFeesFetch()
        startRestrictionCheck()
    }

    fun setConditionNote(text: String) = change { it.copy(conditionNote = text) }

    fun setSku(text: String) = change { it.copy(sku = text) }

    fun setQuantity(quantity: Int) {
        val clamped = quantity.coerceIn(MIN_QUANTITY, MAX_QUANTITY)
        change {
            var next = it.copy(quantity = clamped)
            // 出品結果が未確認の項目は SKU を作り直さない(別の SKU で出品し直すと、二重に出品されうる)。
            if (!isUnconfirmed && it.sku == lastAutoSku) {
                val regenerated = autoSku(clamped)
                lastAutoSku = regenerated
                next = next.copy(sku = regenerated)
            }
            next
        }
    }

    fun setUseFba(value: Boolean) {
        val current = _uiState.value
        if (current.useFba == value) return
        val refill = isUnpricedEdit && current.priceText == lastAutoPriceText
        change {
            val income = if (value) 0 else if (isNew) listingSettings.presets(ShippingKind.INCOME).value.selectedAmount else openedShippingIncome
            val cost = if (value) 0 else if (isNew) listingSettings.presets(ShippingKind.COST).value.selectedAmount else openedShippingCost
            var next = it.copy(useFba = value, shippingIncome = income, shippingCost = cost)
            // FBA の切り替えで「配送料を引くか」が変わるので、新規と自動入力のままの編集は価格を入れ直す。
            // 求められないとき(オファーが無い)は、手入力の価格を消さない。
            if ((isNew || refill) && subtractShipping) {
                autoFillPrice(it.condition, value, income)?.let { price ->
                    next = next.copy(priceText = price.toString())
                    if (refill) lastAutoPriceText = next.priceText
                }
            }
            next
        }
        // 価格の変更で張られた待ちは、直後の取得に置き換わる。
        debounceJob?.cancel()
        startFeesFetch()
    }

    fun setDgHazmat(value: String) = change { it.copy(dgHazmat = if (value == "applicable") "applicable" else "none") }

    fun setDgBatteries(value: String) = change { it.copy(dgBatteries = if (value == "required") "required" else "none") }

    fun setPurchaseDate(epochMs: Long) = change { it.copy(purchaseDate = epochMs) }

    fun setSupplier(name: String?) = change { it.copy(supplier = name) }

    fun setMemo(text: String) = change { it.copy(memo = text) }

    fun retryRestriction() {
        if (source == null) return
        startRestrictionCheck()
    }

    /** 仕入れリストの読み込みの問題(読み出せず保存を止めているときは、保存失敗の文言を変える)。 */
    val loadIssue: StateFlow<PurchaseListStore.LoadIssue?> get() = purchaseList.loadIssue

    fun dismissSaveError() = change { it.copy(saveFailed = false) }

    /** フォームが閉じて ViewModel の保存場所が clear されたとき(通信と待ちを止める)。 */
    override fun onCleared() {
        workJob.cancel()
    }

    // ---- 保存 ----

    fun save() {
        val before = _uiState.value
        if (source == null || before.isDone || !before.canSave) return
        change { it.copy(isSaving = true, saveFailed = false) }
        // 保存はフォームを閉じると、この viewModelScope の作業は取り消される。それでも書き込みが最後まで行われるのは、
        // store の commit が NonCancellable で動くため。
        viewModelScope.launch {
            val s = _uiState.value
            val price = s.priceText.toIntOrNull()
            val purchasePrice = s.purchasePriceText.toIntOrNull()
            val sku = s.sku.trim()
            val memo = s.memo.trim().ifEmpty { null }
            val saved = if (isNew) {
                purchaseList.add(
                    source.copy(
                        condition = s.condition, price = price, quantity = s.quantity, conditionNote = s.conditionNote,
                        sku = sku, useFba = s.useFba, purchasePrice = purchasePrice, shippingCost = s.shippingCost,
                        shippingIncome = s.shippingIncome, purchaseDate = s.purchaseDate, supplier = s.supplier, memo = memo,
                        dgHazmat = s.dgHazmat, dgBatteries = s.dgBatteries,
                    ),
                ) != null
            } else {
                purchaseList.update(source.id) {
                    it.copy(
                        condition = s.condition, price = price, quantity = s.quantity, conditionNote = s.conditionNote,
                        sku = sku, useFba = s.useFba, purchasePrice = purchasePrice, shippingCost = s.shippingCost,
                        shippingIncome = s.shippingIncome, purchaseDate = s.purchaseDate, supplier = s.supplier, memo = memo,
                        dgHazmat = s.dgHazmat, dgBatteries = s.dgBatteries,
                    )
                }
            }
            if (!saved) {
                change { it.copy(isSaving = false, saveFailed = true) }
                return@launch
            }
            // 保存できたときだけ、次の新規の初期値になる記憶を更新する。
            listingSettings.setLastCondition(s.condition)
            s.supplier?.let { listingSettings.setLastSupplier(it) }
            listingSettings.setLastPurchasePrice(purchasePrice)
            change { it.copy(isDone = true) }
        }
    }

    // ---- 手数料 ----

    private fun scheduleFeesFetch() {
        // 価格が変わった時点で、取得中の古い結果は使わない。
        feesGeneration += 1
        debounceJob?.cancel()
        if (_uiState.value.priceText.isEmpty()) {
            change { it.copy(fees = FeesState.Idle) }
            return
        }
        debounceJob = viewModelScope.launch(workJob) {
            delay(feeDebounceMs)
            startFeesFetch()
        }
    }

    private fun startFeesFetch() {
        val item = source ?: return
        val generation = ++feesGeneration
        val s = _uiState.value
        val price = s.priceText.toIntOrNull()
        if (price == null) {
            change { it.copy(fees = FeesState.Idle) }
            return
        }
        val shipping = s.shippingIncome
        val fba = s.useFba
        if (!listingEnabled()) {
            change { it.copy(fees = estimate(price, shipping, fba)) }
            return
        }
        change { it.copy(fees = FeesState.Loading) }
        viewModelScope.launch(workJob) {
            val result = try {
                val r = api.feesEstimate(item.asin, price, shipping, fba)
                FeesState.Loaded(r.total, r.breakdown, isEstimate = false, fbaNeedsLink = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: ApiError.FeesEstimateUnavailable) {
                FeesState.Unavailable(ListingErrorText.message(e, false))
            } catch (_: Exception) {
                estimate(price, shipping, fba)
            }
            // 古い取得の結果は、新しい取得を上書きしない。
            if (generation == feesGeneration) change { it.copy(fees = result) }
        }
    }

    private fun estimate(price: Int, shipping: Int, fba: Boolean): FeesState.Loaded {
        val feeInfo = source?.feeInfo
        val estimate = ListingMath.estimateFees(price, shipping, feeInfo)
        return FeesState.Loaded(estimate.total, ListingMath.estimateBreakdown(estimate, feeInfo), isEstimate = true, fbaNeedsLink = fba)
    }

    // ---- 出品制限 ----

    private fun startRestrictionCheck() {
        val item = source ?: return
        val generation = ++restrictionGeneration
        if (!listingEnabled()) {
            change { it.copy(restriction = RestrictionState.Hidden) }
            return
        }
        val condition = _uiState.value.condition
        change { it.copy(restriction = RestrictionState.Checking) }
        viewModelScope.launch(workJob) {
            val result = try {
                val r = api.listingRestrictions(item.asin, condition)
                if (r.restricted) RestrictionState.Restricted(r.approvalUrl) else RestrictionState.Allowed
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                RestrictionState.Failed
            }
            if (generation == restrictionGeneration) change { it.copy(restriction = result) }
        }
    }

    // ---- 危険物・電池(新規追加のときだけ) ----

    /**
     * カタログ上の電池・危険物の情報で、既定の選択と注意の1行を決める。「あり」へ上げるだけで、利用者が選んだ値を「なし」へ戻さない。
     * 取得に失敗したときは情報なし(null)として扱う(既定は「なし」、注意は出す)。連携していない・Pro でないときは何もしない。
     */
    private fun startDangerousGoodsCheck() {
        val item = source ?: return
        if (!listingEnabled()) return
        viewModelScope.launch(workJob) {
            val info = try {
                api.dangerousGoodsInfo(item.asin)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val defaults = DangerousGoodsDeclaration.defaults(info)
            change {
                it.copy(
                    dgHazmat = if (defaults.hazmat == "applicable") "applicable" else it.dgHazmat,
                    dgBatteries = if (defaults.batteries == "required") "required" else it.dgBatteries,
                    dgShowsCaution = DangerousGoodsDeclaration.shouldShowCaution(info),
                )
            }
        }
    }

    /** Pro かつ出品できる状態(連携済み + 出品者 ID あり)のときだけ、Amazon に問い合わせる。 */
    private fun listingEnabled(): Boolean = entitlements.isPro.value && settings.listingReady.value

    // ---- 部品 ----

    private fun autoFillPrice(condition: ListingConditionType, useFba: Boolean, shippingIncome: Int): Int? {
        val item = source ?: return null
        return ListingMath.autoFillListingPrice(
            item.offersResult, condition, if (useFba) 0 else shippingIncome, subtractShipping, item.landedPrices, item.plainPrices,
        )
    }

    private fun autoSku(quantity: Int): String {
        val item = checkNotNull(source)
        return SkuGenerator.build(skuFormat, item.addedAt, zone, item.asin, item.scannedCode, skuSequence, quantity)
    }

    private fun change(transform: (UiState) -> UiState) = _uiState.update { transform(it).derived() }

    /** 入力から決まる値(粗利益・SKU の注意・保存できるか)を作り直す。 */
    private fun UiState.derived(): UiState {
        val trimmedSku = sku.trim()
        return copy(
            grossProfit = ListingMath.grossProfit(
                priceText.toIntOrNull(), shippingIncome, purchasePriceText.toIntOrNull(),
                (fees as? FeesState.Loaded)?.total, shippingCost, quantity,
            ),
            skuWarning = if (trimmedSku.isNotEmpty() && !SkuGenerator.isValidForListing(trimmedSku)) SKU_WARNING else null,
            canSave = trimmedSku.isNotEmpty() && !isSaving,
        )
    }

    private companion object {
        const val MIN_QUANTITY = 1
        const val MAX_QUANTITY = 99
        fun restoreNotice(previousSku: String) =
            "前回の出品結果を確認できていません。前回のSKU($previousSku)に戻してから、もう一度出品してください。"
        const val SKU_UNCONFIRMED_NOTICE =
            "前回の出品結果を確認できていません。SKUを変えずにもう一度出品してください(SKUを変えると二重に出品されることがあります)。"
        const val SKU_WARNING = "SKUは半角の英数字と . _ - で、40文字以内にしてください(このままでは出品できません)"
    }
}
