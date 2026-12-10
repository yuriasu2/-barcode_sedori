package jp.sellira.sellerlens.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Pro 権利の置き場。段階1は常に非Pro。段階3で購入状態を反映するよう中身を差し替える。 */
class EntitlementStore {
    private val _isPro = MutableStateFlow(false)
    val isPro: StateFlow<Boolean> = _isPro.asStateFlow()
}
