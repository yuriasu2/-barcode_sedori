package jp.sellira.sellerlens.fakes

import jp.sellira.sellerlens.store.SecureStore

class InMemorySecureStore : SecureStore {
    private val map = mutableMapOf<String, String>()

    /** 真のとき set は保存せず false を返す(保存失敗の再現用)。 */
    var failWrites = false

    override fun get(key: String): String? = map[key]

    /** set の呼び出しの記録(key to recreateOnDeadKey)。 */
    val setCalls = mutableListOf<Pair<String, Boolean>>()

    override fun set(key: String, value: String, recreateOnDeadKey: Boolean): Boolean {
        setCalls += key to recreateOnDeadKey
        if (failWrites) return false
        map[key] = value
        return true
    }

    override fun delete(key: String) {
        map.remove(key)
    }
}
