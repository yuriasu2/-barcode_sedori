package jp.sellira.sellerlens.fakes

import jp.sellira.sellerlens.store.SecureStore

class InMemorySecureStore : SecureStore {
    private val map = mutableMapOf<String, String>()

    override fun get(key: String): String? = map[key]

    override fun set(key: String, value: String): Boolean {
        map[key] = value
        return true
    }

    override fun delete(key: String) {
        map.remove(key)
    }
}
