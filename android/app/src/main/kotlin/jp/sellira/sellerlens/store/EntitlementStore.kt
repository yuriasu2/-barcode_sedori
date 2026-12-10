package jp.sellira.sellerlens.store

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Pro 権利の置き場。Pro かどうかはサーバーが返した値だけで決める。
 * デバッグビルドだけ、設定で Pro を強制できる。
 */
class EntitlementStore(
    initialServerPro: Boolean = false,
    private val prefs: KeyValueStore? = null,
    private val isDebug: Boolean = false,
) {
    private var serverPro = initialServerPro
    private val _debugForcePro = MutableStateFlow(isDebug && prefs?.getBoolean(KEY_DEBUG_FORCE_PRO) == true)
    private val _isPro = MutableStateFlow(initialServerPro || _debugForcePro.value)

    /** serverPro || (isDebug && debugForcePro) */
    val isPro: StateFlow<Boolean> = _isPro.asStateFlow()
    val debugForcePro: StateFlow<Boolean> = _debugForcePro.asStateFlow()

    @Synchronized
    fun setServerPro(value: Boolean) {
        serverPro = value
        recompute()
    }

    /** isDebug のときだけ効く。 */
    @Synchronized
    fun setDebugForcePro(value: Boolean) {
        if (!isDebug) return
        prefs?.put(KEY_DEBUG_FORCE_PRO, value)
        _debugForcePro.value = value
        recompute()
    }

    private fun recompute() {
        _isPro.value = serverPro || _debugForcePro.value
    }

    private companion object {
        const val KEY_DEBUG_FORCE_PRO = "settings.debugForcePro"
    }
}
