package cn.edu.ustc.scheduler.feature.campus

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
 * Keeps the CAS login cookie (SOURCEID_TGC) encrypted with an AES-GCM key that never leaves
 * Android Keystore. Only the ciphertext and IV are written to SharedPreferences.
 */
class CredentialVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun hasTgc(): Boolean = prefs.contains(KEY_TGC)

    fun saveTgc(tgc: String) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.doFinal(tgc.toByteArray(Charsets.UTF_8))
        prefs.edit {
            putString(KEY_TGC, Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP))
        }
    }

    /** Null when nothing is stored or the Keystore key is gone (e.g. after a security reset). */
    fun loadTgc(): String? {
        val stored = prefs.getString(KEY_TGC, null) ?: return null
        return runCatching {
            val (iv, sealed) = stored.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(sealed), Charsets.UTF_8)
        }.getOrElse {
            clear()
            null
        }
    }

    fun clear() = prefs.edit { remove(KEY_TGC) }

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

    private companion object {
        const val FILE = "campus_vault"
        const val KEY_TGC = "tgc"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "campus_tgc_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
