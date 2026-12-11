package jp.sellira.sellerlens.models

import kotlinx.serialization.Serializable

/** 送料設定で登録する名前付きの金額(配送料・発送費用で共用)。 */
@Serializable
data class ShippingPreset(val id: String, val name: String, val amount: Int)

data class ShippingPresetList(val presets: List<ShippingPreset>, val selectedId: String?) {
    /** 選択中の金額。未選択・選択中の ID が一覧に無いときは 0。 */
    val selectedAmount: Int get() = presets.firstOrNull { it.id == selectedId }?.amount ?: 0
}

object ShippingPresetInput {
    data class Errors(val name: String?, val amount: String?)

    /** 名前は前後の空白を除いて調べる。0 円は可。 */
    fun validate(name: String, amountText: String, existingNames: List<String>): Errors {
        val trimmed = name.trim()
        val nameError = when {
            trimmed.isEmpty() -> "名前が入力されていません"
            existingNames.contains(trimmed) -> "同じ名前が既に登録されています"
            else -> null
        }
        val amount = amountText.trim().takeIf { text -> text.isNotEmpty() && text.all { it in '0'..'9' } }?.toIntOrNull()
        return Errors(nameError, if (amount == null) "金額が入力されていません" else null)
    }
}
