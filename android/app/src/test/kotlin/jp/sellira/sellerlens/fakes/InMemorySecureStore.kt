package jp.sellira.sellerlens.fakes

import jp.sellira.sellerlens.store.SecureStore

class InMemorySecureStore : SecureStore {
    private val map = mutableMapOf<String, String>()

    /** 真のとき set は保存せず false を返す(保存失敗の再現用)。 */
    var failWrites = false

    override fun get(key: String): String? = map[key]

    override fun set(key: String, value: String): Boolean {
        if (failWrites) return false
        map[key] = value
        return true
    }

    override fun delete(key: String) {
        map.remove(key)
    }
}
