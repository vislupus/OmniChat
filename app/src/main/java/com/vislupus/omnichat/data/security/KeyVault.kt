package com.vislupus.omnichat.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores user-provided API keys encrypted with an AES-256-GCM key that never leaves the
 * Android Keystore. Ciphertext lives in a private preferences file that is excluded from
 * backup and from export. Keys are never logged.
 */
class KeyVault(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("vault", Context.MODE_PRIVATE)
    private val cache = HashMap<String, String?>()
    private val _version = MutableStateFlow(0)

    /** Increments whenever a key is added, changed or removed (lets the UI refresh). */
    val version: StateFlow<Int> = _version.asStateFlow()

    @Synchronized
    fun get(providerId: String): String? {
        if (cache.containsKey(providerId)) return cache[providerId]
        val stored = prefs.getString(prefKey(providerId), null)
        val value = stored?.let { decrypt(it) }
        if (stored != null && value == null) {
            // Keystore key was invalidated (e.g. device credential reset): drop unusable ciphertext.
            prefs.edit().remove(prefKey(providerId)).apply()
        }
        cache[providerId] = value
        return value
    }

    fun has(providerId: String): Boolean = !get(providerId).isNullOrBlank()

    @Synchronized
    fun put(providerId: String, apiKey: String?) {
        val trimmed = apiKey?.trim().orEmpty()
        if (trimmed.isEmpty()) {
            prefs.edit().remove(prefKey(providerId)).apply()
            cache[providerId] = null
        } else {
            prefs.edit().putString(prefKey(providerId), encrypt(trimmed)).apply()
            cache[providerId] = trimmed
        }
        _version.value++
    }

    private fun prefKey(id: String) = "key.$id"

    private fun secretKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE).apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE)
        gen.init(
            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build(),
        )
        return gen.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val ct = cipher.doFinal(plain.toByteArray(Charsets.UTF_8))
        val enc = Base64.getEncoder()
        return enc.encodeToString(cipher.iv) + ":" + enc.encodeToString(ct)
    }

    private fun decrypt(stored: String): String? = try {
        val (ivB64, ctB64) = stored.split(":", limit = 2)
        val dec = Base64.getDecoder()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, dec.decode(ivB64)))
        String(cipher.doFinal(dec.decode(ctB64)), Charsets.UTF_8)
    } catch (_: Exception) {
        null
    }

    private companion object {
        const val KEYSTORE = "AndroidKeyStore"
        const val ALIAS = "omnichat_api_keys_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
