package jp.sellira.sellerlens.store

import android.annotation.SuppressLint
import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.os.Build
import androidx.annotation.RequiresApi
import android.security.KeyStoreException
import java.security.InvalidKeyException
import java.security.KeyStore
import java.security.UnrecoverableKeyException
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** 秘密値(SP-API の refresh token、セラーID、Keepa キー)の保存先。失敗しても例外は投げない。 */
interface SecureStore {
    fun get(key: String): String?

    /**
     * 保存できたら true。鍵の用意や暗号化に失敗したら false。
     * [recreateOnDeadKey] が true のときだけ、鍵が使えないと確定した場合に、保存を空にして鍵を作り直してよい
     * (利用者が今まさに行っている操作用: 連携・Keepa キーの保存、課金の購入の開始・購入フローの結果の検証・復元。
     * 約15分ごとの更新や起動時・復帰時の自動の同期など、裏の保存では false のままにする)。
     */
    fun set(key: String, value: String, recreateOnDeadKey: Boolean = false): Boolean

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

/** [KeystoreSecureStore] の保存先。SharedPreferences を包む実装と、テスト用のメモリ実装を差し替えられる。 */
internal interface SecureBacking {
    /** 文字列以外が入っていたら、その項目を消して null。 */
    fun read(key: String): String?

    /** 同期で書く。書けたら true。 */
    fun write(key: String, value: String): Boolean

    fun remove(key: String)

    /** 全項目を消す。消せたら true。 */
    fun clear(): Boolean
}

internal class SharedPrefsBacking(private val prefs: SharedPreferences) : SecureBacking {
    override fun read(key: String): String? = try {
        prefs.getString(key, null)
    } catch (_: ClassCastException) {
        prefs.edit().remove(key).apply()
        null
    }

    // commit() は意図的: 保存できたかどうかを戻り値で呼び出し側へ伝える必要がある。
    @SuppressLint("ApplySharedPref")
    override fun write(key: String, value: String): Boolean = prefs.edit().putString(key, value).commit()

    override fun remove(key: String) {
        prefs.edit().remove(key).apply()
    }

    @SuppressLint("ApplySharedPref")
    override fun clear(): Boolean = prefs.edit().clear().commit()
}

/**
 * Android Keystore の鍵(別名は [keyAlias])で暗号化し、SharedPreferences に保存する。
 * Keystore が使えない端末状態(復元後・画面ロック変更後など)でもアプリを落とさない:
 * set は false、get は null を返す。get が保存項目を消すのは、データ自体が壊れていると確定したときだけ。
 *
 * 鍵の作り直し(保存を全部消す)は破壊的なので、次の条件がそろったときだけ行う。
 * Android は一時的な不調を含むほぼすべての鍵のエラーを [InvalidKeyException] / [UnrecoverableKeyException] に包むため、
 * 例外の種類だけでは「鍵が恒久的に壊れた」と言えない。そこで set は、
 * (1) その2種類の例外で失敗したら、鍵を読み直して1回だけやり直す(一時的な不調はこれで通ることが多い)。
 * (2) やり直しも失敗したら、`recreateOnDeadKey` が false(約15分ごとの課金の資格の更新などの裏の保存)なら何も消さず false。
 * (3) `recreateOnDeadKey` が true(利用者の操作から始まる保存)で、かつ [isTransient] が「一時的」と判定しないときだけ、
 *     保存を空にして鍵を作り直し、1回だけ書く。
 * 書き込み失敗・それ以外の例外では作り直さない。
 */
class KeystoreSecureStore internal constructor(
    private val backing: SecureBacking,
    private val loadKey: () -> SecretKey,
    private val recreateKey: () -> SecretKey, // 鍵を消して作り直し、新しい鍵を返す
    private val isTransient: (Throwable) -> Boolean = { false },
) : SecureStore {
    constructor(
        context: Context,
        keyAlias: String = DEFAULT_KEY_ALIAS,
        prefsName: String = DEFAULT_PREFS_NAME,
    ) : this(
        SharedPrefsBacking(context.applicationContext.getSharedPreferences(prefsName, Context.MODE_PRIVATE)),
        { loadOrCreateKey(keyAlias) },
        { recreateKeystoreKey(keyAlias) },
        { isTransientKeystoreFailure(it) },
    )

    private val codec = SecureCodec { loadKey() }

    override fun get(key: String): String? {
        val encoded = backing.read(key) ?: return null
        return when (val result = codec.open(encoded)) {
            is DecryptResult.Ok -> result.value
            DecryptResult.BadData -> {
                // 読んだ後に別の set で書き換わっていたら消さない
                if (backing.read(key) == encoded) backing.remove(key)
                null
            }
            // 鍵や暗号器の一時的な不調かもしれない。有効な値を消さない。
            DecryptResult.Unavailable -> null
        }
    }

    /** 暗号化 → 作り直し → 書き込みを1本に直列化する(作り直しの clear が、並行する set の書き込みを消さないように)。 */
    private val setLock = Any()

    override fun set(key: String, value: String, recreateOnDeadKey: Boolean): Boolean =
        synchronized(setLock) { setLocked(key, value, recreateOnDeadKey) }

    private fun isKeyFailure(e: Exception) = e is InvalidKeyException || e is UnrecoverableKeyException

    private fun setLocked(key: String, value: String, recreateOnDeadKey: Boolean): Boolean {
        var failure: Exception? = null
        var encoded: String? = null
        // 1回目。鍵のエラーなら、鍵を読み直して1回だけやり直す(待ち時間は入れない)。
        for (attempt in 0..1) {
            try {
                encoded = codec.encrypt(value)
                break
            } catch (e: Exception) {
                if (!isKeyFailure(e)) return false
                failure = e
            }
        }
        if (encoded == null) {
            val last = failure ?: return false
            if (!recreateOnDeadKey || isTransient(last)) return false
            return recreateAndSet(key, value)
        }
        return try {
            backing.write(key, encoded)
        } catch (_: Exception) {
            false
        }
    }

    /** 鍵が恒久的に使えないとき。古い暗号文は読めないので保存を空にし、鍵を作り直して1回だけ書く。 */
    private fun recreateAndSet(key: String, value: String): Boolean = try {
        // 読めない古い項目を残したまま進まない
        if (!backing.clear()) return false
        val fresh = recreateKey()
        backing.write(key, SecureCodec { fresh }.encrypt(value))
    } catch (_: Exception) {
        false
    }

    override fun delete(key: String) {
        backing.remove(key)
    }

    companion object {
        /** API 33 以上で、原因が一時的と分かる Keystore の失敗か。33 未満では判定できないので常に false。 */
        private fun isTransientKeystoreFailure(e: Throwable): Boolean =
            Build.VERSION.SDK_INT >= 33 && transientOnApi33(e)

        @RequiresApi(33)
        private fun transientOnApi33(e: Throwable): Boolean = (e.cause as? KeyStoreException)?.isTransientFailure == true

        const val DEFAULT_KEY_ALIAS = "sellerlens.secure.v1"
        const val DEFAULT_PREFS_NAME = "secure_store"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private val keyLock = Any()

        private fun loadOrCreateKey(alias: String): SecretKey = synchronized(keyLock) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            (keyStore.getKey(alias, null) as? SecretKey) ?: createKey(alias)
        }

        private fun recreateKeystoreKey(alias: String): SecretKey = synchronized(keyLock) {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            keyStore.deleteEntry(alias)
            createKey(alias)
        }

        private fun createKey(alias: String): SecretKey {
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .setUserAuthenticationRequired(false)
                    .build(),
            )
            return generator.generateKey()
        }
    }
}
