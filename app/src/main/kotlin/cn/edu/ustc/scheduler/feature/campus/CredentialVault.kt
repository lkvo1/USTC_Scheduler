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
 * Keeps the CAS login cookie (SOURCEID_TGC), and the student ID and password when the user turns
 * on automatic re-login, encrypted with an AES-GCM key that never leaves Android Keystore. Only
 * ciphertext and IV are written to SharedPreferences.
 */
class CredentialVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun hasTgc(): Boolean = prefs.contains(KEY_TGC)

    fun saveTgc(tgc: String) {
        // Synchronous: a background re-login may be followed at once by the process being killed.
        prefs.edit(commit = true) { putString(KEY_TGC, seal(tgc)) }
    }

    /** Null when nothing is stored or the Keystore key is gone (e.g. after a security reset). */
    fun loadTgc(): String? = open(KEY_TGC) ?: run {
        clear()
        null
    }

    /** Synchronous as well: the debug checks and the background job may end the process right after. */
    fun clear() = prefs.edit(commit = true) { remove(KEY_TGC) }

    fun hasAccount(): Boolean = prefs.contains(KEY_ACCOUNT)

    /** Saved only after the pair signed in successfully; see CampusRepository.saveAccount. */
    fun saveAccount(username: String, password: String) {
        prefs.edit(commit = true) { putString(KEY_ACCOUNT, seal(username + SEPARATOR + password)) }
    }

    /** (student ID, password), or null when none is saved or it can no longer be decrypted. */
    fun loadAccount(): Pair<String, String>? {
        val plain = open(KEY_ACCOUNT) ?: run {
            clearAccount()
            return null
        }
        return plain.substringBefore(SEPARATOR) to plain.substringAfter(SEPARATOR)
    }

    fun clearAccount() = prefs.edit(commit = true) { remove(KEY_ACCOUNT) }

    private fun seal(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val sealed = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP)
    }

    private fun open(name: String): String? {
        val stored = prefs.getString(name, null) ?: return null
        return runCatching {
            val (iv, sealed) = stored.split(':', limit = 2).map { Base64.decode(it, Base64.NO_WRAP) }
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(sealed), Charsets.UTF_8)
        }.getOrNull()
    }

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
        const val KEY_ACCOUNT = "account"
        // Student IDs never contain NUL, so the first one separates ID from password.
        const val SEPARATOR = "\u0000"
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "campus_tgc_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
