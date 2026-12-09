package jp.sellira.sellerlens.fakes

import jp.sellira.sellerlens.store.KeyValueStore

class InMemoryKeyValueStore : KeyValueStore {
    private val map = mutableMapOf<String, Any>()

    override fun getString(key: String): String? = map[key] as? String

    override fun getBoolean(key: String): Boolean? = map[key] as? Boolean

    override fun getInt(key: String): Int? = map[key] as? Int

    override fun put(key: String, value: Any?) {
        if (value == null) map.remove(key) else map[key] = value
    }
}
