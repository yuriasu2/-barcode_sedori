package jp.sellira.sellerlens.store

import java.util.UUID
import jp.sellira.sellerlens.api.apiJson
import jp.sellira.sellerlens.models.ListingConditionType
import jp.sellira.sellerlens.models.ShippingPreset
import jp.sellira.sellerlens.models.ShippingPresetInput
import jp.sellira.sellerlens.models.ShippingPresetList
import jp.sellira.sellerlens.models.SkuComponent
import jp.sellira.sellerlens.models.SkuGenerator
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer

/** 配送料(購入者が払う)/ 発送費用(自分が払う)。 */
enum class ShippingKind { INCOME, COST }

/**
 * 出品まわりの設定(説明文テンプレート、SKU 書式、送料プリセット、仕入先など)。
 * 保存キーと既定値は iOS の SettingsStore と同じ。仕入れ・出品の画面はこの store を通して読み書きする。
 */
class ListingSettingsStore(
    private val prefs: KeyValueStore,
    private val newId: () -> String = { UUID.randomUUID().toString() },
) {
    /** プリセットと仕入先の読み書きを直列にする(複数の画面から呼ばれうる)。 */
    private val lock = Any()

    private val _templates = MutableStateFlow(
        ListingConditionType.entries.associateWith { prefs.getString(templateKey(it)) ?: defaultTemplate(it) },
    )
    val templates: StateFlow<Map<ListingConditionType, String>> = _templates.asStateFlow()

    fun template(condition: ListingConditionType): String = _templates.value.getValue(condition)

    fun setTemplate(condition: ListingConditionType, text: String) = synchronized(lock) {
        _templates.value = _templates.value + (condition to text)
        prefs.put(templateKey(condition), text)
    }

    private val _skuFormat = MutableStateFlow(SkuGenerator.decode(prefs.getString(SKU_FORMAT)))
    val skuFormat: StateFlow<List<SkuComponent>> = _skuFormat.asStateFlow()

    fun setSkuFormat(format: List<SkuComponent>) {
        _skuFormat.value = format
        prefs.put(SKU_FORMAT, SkuGenerator.encode(format))
    }

    private val _preventDuplicateSku = MutableStateFlow(prefs.getBoolean(PREVENT_DUPLICATE_SKU) ?: true)
    val preventDuplicateSku: StateFlow<Boolean> = _preventDuplicateSku.asStateFlow()

    fun setPreventDuplicateSku(value: Boolean) {
        _preventDuplicateSku.value = value
        prefs.put(PREVENT_DUPLICATE_SKU, value)
    }

    private val _lastCondition = MutableStateFlow(ListingConditionType.fromWire(prefs.getString(LAST_CONDITION)))
    val lastCondition: StateFlow<ListingConditionType?> = _lastCondition.asStateFlow()

    fun setLastCondition(condition: ListingConditionType) {
        _lastCondition.value = condition
        prefs.put(LAST_CONDITION, condition.wire)
    }

    private val _useFbaDefault = MutableStateFlow(prefs.getBoolean(USE_FBA_DEFAULT) ?: false)
    val useFbaDefault: StateFlow<Boolean> = _useFbaDefault.asStateFlow()

    fun setUseFbaDefault(value: Boolean) {
        _useFbaDefault.value = value
        prefs.put(USE_FBA_DEFAULT, value)
    }

    private val _subtractShippingFromLowest = MutableStateFlow(prefs.getBoolean(SUBTRACT_SHIPPING) ?: false)
    val subtractShippingFromLowest: StateFlow<Boolean> = _subtractShippingFromLowest.asStateFlow()

    fun setSubtractShippingFromLowest(value: Boolean) {
        _subtractShippingFromLowest.value = value
        prefs.put(SUBTRACT_SHIPPING, value)
    }

    private val presetFlows = ShippingKind.entries.associateWith { MutableStateFlow(loadPresets(it)) }

    fun presets(kind: ShippingKind): StateFlow<ShippingPresetList> = presetFlows.getValue(kind).asStateFlow()

    /** 検証は [ShippingPresetInput.validate]。通れば足す。その種類が未選択なら足したものを選択する。 */
    fun addPreset(kind: ShippingKind, name: String, amountText: String): ShippingPresetInput.Errors = synchronized(lock) {
        val flow = presetFlows.getValue(kind)
        val current = flow.value
        val errors = ShippingPresetInput.validate(name, amountText, current.presets.map { it.name })
        if (errors.name != null || errors.amount != null) return@synchronized errors
        val amount = amountText.trim().toInt()
        val preset = ShippingPreset(newId(), name.trim(), amount)
        val selected = current.selectedId?.takeIf { id -> current.presets.any { it.id == id } } ?: preset.id
        store(kind, ShippingPresetList(current.presets + preset, selected))
        errors
    }

    /** 選択中を消したら未選択に戻す(別のものを勝手に選ばない)。 */
    fun removePreset(kind: ShippingKind, id: String) = synchronized(lock) {
        val current = presetFlows.getValue(kind).value
        val selected = current.selectedId?.takeIf { it != id }
        store(kind, ShippingPresetList(current.presets.filter { it.id != id }, selected))
    }

    fun selectPreset(kind: ShippingKind, id: String) = synchronized(lock) {
        val current = presetFlows.getValue(kind).value
        if (current.presets.none { it.id == id }) return@synchronized
        store(kind, current.copy(selectedId = id))
    }

    fun setPresetAmount(kind: ShippingKind, id: String, amount: Int) = synchronized(lock) {
        val current = presetFlows.getValue(kind).value
        store(kind, current.copy(presets = current.presets.map { if (it.id == id) it.copy(amount = amount) else it }))
    }

    private fun store(kind: ShippingKind, list: ShippingPresetList) {
        presetFlows.getValue(kind).value = list
        prefs.put(presetsKey(kind), apiJson.encodeToString(presetSerializer, list.presets))
        prefs.put(selectedKey(kind), list.selectedId)
    }

    private fun loadPresets(kind: ShippingKind): ShippingPresetList {
        val presets = prefs.getString(presetsKey(kind))
            ?.let { runCatching { apiJson.decodeFromString(presetSerializer, it) }.getOrNull() }
            ?: emptyList()
        return ShippingPresetList(presets, prefs.getString(selectedKey(kind)))
    }

    private val _suppliers = MutableStateFlow(
        prefs.getString(SUPPLIERS)
            ?.let { runCatching { apiJson.decodeFromString(stringListSerializer, it) }.getOrNull() }
            ?: emptyList(),
    )
    val suppliers: StateFlow<List<String>> = _suppliers.asStateFlow()

    /** 前後の空白を除いて空でなく、完全一致の重複が無ければ足す。 */
    fun addSupplier(name: String): Boolean = synchronized(lock) {
        val trimmed = name.trim()
        if (trimmed.isEmpty() || trimmed in _suppliers.value) return@synchronized false
        saveSuppliers(_suppliers.value + trimmed)
        true
    }

    fun removeSupplier(name: String) = synchronized(lock) {
        saveSuppliers(_suppliers.value.filter { it != name })
    }

    private fun saveSuppliers(list: List<String>) {
        _suppliers.value = list
        prefs.put(SUPPLIERS, apiJson.encodeToString(stringListSerializer, list))
    }

    val lastSupplier: String? get() = prefs.getString(LAST_SUPPLIER)

    fun setLastSupplier(name: String) = prefs.put(LAST_SUPPLIER, name)

    val lastPurchasePrice: Int? get() = prefs.getInt(LAST_PURCHASE_PRICE)

    /** null なら消す(0 は 0 として残る)。 */
    fun setLastPurchasePrice(price: Int?) = prefs.put(LAST_PURCHASE_PRICE, price)

    private companion object {
        val presetSerializer = ListSerializer(ShippingPreset.serializer())
        val stringListSerializer = ListSerializer(String.serializer())

        const val SKU_FORMAT = "settings.listing.skuFormat"
        const val PREVENT_DUPLICATE_SKU = "settings.preventDuplicateSku"
        const val LAST_CONDITION = "settings.listing.lastCondition"
        const val USE_FBA_DEFAULT = "purchase.useFbaDefault"
        const val SUBTRACT_SHIPPING = "purchase.subtractShippingFromLowest"
        const val SUPPLIERS = "purchase.suppliers"
        const val LAST_SUPPLIER = "purchase.lastSupplier"
        const val LAST_PURCHASE_PRICE = "purchase.lastPurchasePrice"

        fun presetsKey(kind: ShippingKind) =
            if (kind == ShippingKind.INCOME) "purchase.shippingIncomePresets" else "purchase.shippingCostPresets"

        fun selectedKey(kind: ShippingKind) =
            if (kind == ShippingKind.INCOME) "purchase.shippingIncomeSelectedId" else "purchase.shippingCostSelectedId"

        fun templateKey(condition: ListingConditionType) = when (condition) {
            ListingConditionType.NEW_NEW -> "settings.listing.template.new"
            ListingConditionType.USED_LIKE_NEW -> "settings.listing.template.likeNew"
            ListingConditionType.USED_VERY_GOOD -> "settings.listing.template.veryGood"
            ListingConditionType.USED_GOOD -> "settings.listing.template.good"
            ListingConditionType.USED_ACCEPTABLE -> "settings.listing.template.acceptable"
        }

        fun defaultTemplate(condition: ListingConditionType) = when (condition) {
            ListingConditionType.NEW_NEW -> "新品・未使用品です。丁寧に梱包してお届けします。"
            ListingConditionType.USED_LIKE_NEW -> "使用感がほとんど無い美品です。目立った傷・汚れはありません。丁寧に梱包してお届けします。"
            ListingConditionType.USED_VERY_GOOD -> "使用感は少なく良好な状態です。目立つ傷・汚れはありません。丁寧に梱包してお届けします。"
            ListingConditionType.USED_GOOD -> "通常の使用感がありますが、問題なくお使いいただけます。検品のうえ丁寧に梱包してお届けします。"
            ListingConditionType.USED_ACCEPTABLE -> "使用感・傷みがありますが、使用には支障ありません。状態をご了承のうえご購入ください。"
        }
    }
}
