package cn.edu.ustc.scheduler.feature.triage

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * API keys for the AI and Jev judges and the mailbox's client password, encrypted with an
 * AES-GCM key held in Android Keystore. Only ciphertext and IV reach SharedPreferences; secrets
 * never go to logs.
 */
class SecretStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun get(name: String): String {
        val stored = prefs.getString(name, null) ?: return ""
        return runCatching {
            val (iv, sealed) = stored.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(sealed), Charsets.UTF_8)
        }.getOrElse {
            prefs.edit { remove(name) }
            ""
        }
    }

    @Suppress("ApplySharedPref", "UseKtx")
    fun put(name: String, value: String) {
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            check(prefs.edit().remove(name).commit()) { "无法保存密钥变更" }
            return
        }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.doFinal(trimmed.toByteArray(Charsets.UTF_8))
        val encrypted = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP)
        check(prefs.edit().putString(name, encrypted).commit()) { "无法保存密钥变更" }
    }

    companion object {
        @Synchronized
        private fun key(): SecretKey {
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
            generator.init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build(),
            )
            return generator.generateKey()
        }

        internal fun seal(id: String, data: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, key())
            cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
            return cipher.iv + cipher.doFinal(data)
        }

        internal fun unseal(id: String, bytes: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
            cipher.updateAAD(id.toByteArray(Charsets.UTF_8))
            return cipher.doFinal(bytes, 12, bytes.size - 12)
        }

        const val LLM_KEY = "llm_key"
        const val JEV_KEY = "jev_key"
        /** The USTC mailbox's client password (feature/mail). */
        const val MAIL_PASSWORD = "mail_password"
        private const val FILE = "triage_secrets"
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "triage_secrets_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
