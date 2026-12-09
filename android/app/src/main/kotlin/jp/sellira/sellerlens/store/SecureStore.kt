package jp.sellira.sellerlens.store

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 秘密値(SP-API の refresh token、セラーID、Keepa キー)の保存先。失敗しても例外は投げない。 */
interface SecureStore {
    fun get(key: String): String?

    /** 保存できたら true。鍵の用意や暗号化に失敗したら false。 */
    fun set(key: String, value: String): Boolean

    fun delete(key: String)
}

/**
 * AES-256-GCM。出力は Base64(12バイトの乱数 IV ‖ 暗号文+タグ)。
 * 鍵は呼び出しごとに [key] から取る(Keystore の鍵を差し込めるようにするため)。
 */
class SecureCodec(private val key: () -> SecretKey) {
    private val random = SecureRandom()

    fun encrypt(plain: String): String {
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, iv))
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(iv + sealed)
    }

    /** 形式違い・鍵違い・改ざんのいずれでも例外を投げず null を返す。 */
    fun decrypt(encoded: String): String? = try {
        val raw = Base64.getDecoder().decode(encoded)
        if (raw.size < IV_BYTES + TAG_BITS / 8) {
            null
        } else {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, IV_BYTES)))
            String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8)
        }
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val IV_BYTES = 12
        const val TAG_BITS = 128
    }
}

/**
 * Android Keystore の鍵(別名 sellerlens.secure.v1)で暗号化し、SharedPreferences `secure_store` に保存する。
 * Keystore が使えない端末状態(復元後・画面ロック変更後など)でもアプリを落とさない:
 * set は false、get は null を返す。
 */
class KeystoreSecureStore(context: Context) : SecureStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val codec = SecureCodec { loadOrCreateKey() }

    override fun get(key: String): String? {
        val encoded = prefs.getString(key, null) ?: return null
        val plain = try {
            codec.decrypt(encoded)
        } catch (_: Exception) {
            null
        }
        if (plain == null) prefs.edit().remove(key).apply()
        return plain
    }

    override fun set(key: String, value: String): Boolean = try {
        prefs.edit().putString(key, codec.encrypt(value)).commit()
    } catch (_: Exception) {
        false
    }

    override fun delete(key: String) {
        prefs.edit().remove(key).apply()
    }

    @Synchronized
    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .setUserAuthenticationRequired(false)
                .setRandomizedEncryptionRequired(false)
                .build(),
        )
        return generator.generateKey()
    }

    private companion object {
        const val PREFS_NAME = "secure_store"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "sellerlens.secure.v1"
    }
}
