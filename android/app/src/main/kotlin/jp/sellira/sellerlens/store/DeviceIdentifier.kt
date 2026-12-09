package jp.sellira.sellerlens.store

import android.annotation.SuppressLint
import android.content.Context
import java.util.UUID

private const val KNOWN_BAD_ANDROID_ID = "9774d56d682e549c"

/** ANDROID_ID から端末識別子を導く。生の ANDROID_ID は端末の外へ出さない。使えない値なら null。 */
fun deriveDeviceId(androidId: String?): String? {
    val trimmed = androidId?.trim().orEmpty()
    if (trimmed.isEmpty() || trimmed == KNOWN_BAD_ANDROID_ID) return null
    return UUID.nameUUIDFromBytes("jp.sellira.sellerlens.device:$androidId".toByteArray(Charsets.UTF_8)).toString()
}

fun interface FallbackIdStore {
    fun getOrCreate(create: () -> String): String
}

/** X-Device-Id とリワード広告の custom_data の両方に使う唯一の端末識別子。 */
class DeviceIdentifier(androidId: String?, fallback: FallbackIdStore) {
    val current: String = deriveDeviceId(androidId) ?: fallback.getOrCreate { UUID.randomUUID().toString() }
}

class SharedPrefsFallbackIdStore(context: Context) : FallbackIdStore {
    private val prefs = context.applicationContext.getSharedPreferences("device", Context.MODE_PRIVATE)

    // commit() は意図的: 識別子を使い始める前にディスクへ確実に書いておく必要がある。
    @SuppressLint("ApplySharedPref")
    @Synchronized
    override fun getOrCreate(create: () -> String): String {
        prefs.getString(KEY, null)?.let { return it }
        val created = create()
        prefs.edit().putString(KEY, created).commit()
        return created
    }

    private companion object {
        const val KEY = "device.identifier"
    }
}
