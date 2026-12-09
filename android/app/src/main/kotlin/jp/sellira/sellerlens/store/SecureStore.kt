package jp.sellira.sellerlens.store

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyStore
import java.util.Base64
import javax.crypto.AEADBadTagException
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

sealed interface DecryptResult {
    data class Ok(val value: String) : DecryptResult

    /** Base64 が不正、短すぎる、または GCM の認証に失敗した(保存データ側の問題)。 */
    data object BadData : DecryptResult

    /** 鍵を取れない、または暗号器がそれ以外の理由で失敗した(一時的な問題の可能性がある)。 */
    data object Unavailable : DecryptResult
}

/**
 * AES-256-GCM。出力は Base64(12バイトの IV(プロバイダが乱数で生成) ‖ 暗号文+タグ)。
 * 鍵は呼び出しごとに [key] から取る(Keystore の鍵を差し込めるようにするため)。
 */
class SecureCodec(private val key: () -> SecretKey) {
    fun encrypt(plain: String): String {
        // IV は暗号プロバイダ(JVM / Android Keystore)に生成させる。呼び出し側で指定しない。
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        check(iv != null && iv.size == IV_BYTES) { "unexpected GCM IV length" }
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.getEncoder().encodeToString(iv + sealed)
    }

    /** [open] の結果だけを返す薄いラッパー。例外は投げない。 */
    fun decrypt(encoded: String): String? = (open(encoded) as? DecryptResult.Ok)?.value

    /**
     * 復号結果を、保存データの問題([DecryptResult.BadData])と
     * 鍵・暗号器側の問題([DecryptResult.Unavailable])に分けて返す。例外は投げない。
     */
    fun open(encoded: String): DecryptResult {
        val raw = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            return DecryptResult.BadData
        }
        if (raw.size < IV_BYTES + TAG_BITS / 8) return DecryptResult.BadData
        return try {
            val secretKey = key()
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_BITS, raw.copyOfRange(0, IV_BYTES)))
            DecryptResult.Ok(String(cipher.doFinal(raw, IV_BYTES, raw.size - IV_BYTES), Charsets.UTF_8))
        } catch (e: Exception) {
            if (e is AEADBadTagException || e.cause is AEADBadTagException) DecryptResult.BadData else DecryptResult.Unavailable
        }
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
 * set は false、get は null を返す。get が保存項目を消すのは、データ自体が壊れていると確定したときだけ。
 */
class KeystoreSecureStore internal constructor(
    private val prefs: SharedPreferences,
    private val codec: SecureCodec,
) : SecureStore {
    constructor(context: Context) : this(
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE),
        SecureCodec { loadOrCreateKey() },
    )

    override fun get(key: String): String? {
        val encoded = try {
            prefs.getString(key, null)
        } catch (_: ClassCastException) {
            // String 以外が入っている = 壊れたデータ
            prefs.edit().remove(key).apply()
            return null
        } ?: return null
        return when (val result = codec.open(encoded)) {
            is DecryptResult.Ok -> result.value
            DecryptResult.BadData -> {
                // 読んだ後に別の set で書き換わっていたら消さない
                if (prefs.getString(key, null) == encoded) prefs.edit().remove(key).apply()
                null
            }
            // 鍵や暗号器の一時的な不調かもしれない。有効な値を消さない。
            DecryptResult.Unavailable -> null
        }
    }

    // commit() は意図的: 保存できたかどうかを戻り値で呼び出し側へ伝える必要がある。
    @SuppressLint("ApplySharedPref")
    override fun set(key: String, value: String): Boolean = try {
        prefs.edit().putString(key, codec.encrypt(value)).commit()
    } catch (_: Exception) {
        false
    }

    override fun delete(key: String) {
        prefs.edit().remove(key).apply()
    }

    companion object {
        private const val PREFS_NAME = "secure_store"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "sellerlens.secure.v1"
        private val keyLock = Any()

        private fun loadOrCreateKey(): SecretKey = synchronized(keyLock) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(KEY_ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
            generator.generateKey()
        }
    }
}
