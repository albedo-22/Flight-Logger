package com.flightlogger.app.data.local

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

interface SecretStore {
    fun getGeminiApiKey(): String
    fun saveGeminiApiKey(apiKey: String)
    fun clearGeminiApiKey()
}

class InMemorySecretStore(initialGeminiApiKey: String = "") : SecretStore {
    @Volatile
    private var geminiKey: String = initialGeminiApiKey.trim()

    override fun getGeminiApiKey(): String = geminiKey

    override fun saveGeminiApiKey(apiKey: String) {
        geminiKey = apiKey.trim()
    }

    override fun clearGeminiApiKey() {
        geminiKey = ""
    }
}

object AesGcmCrypto {
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val TAG_LENGTH_BITS = 128

    fun encrypt(plaintext: String, secretKey: SecretKey): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(StandardCharsets.UTF_8))
        val encoder = Base64.getEncoder()
        return "${encoder.encodeToString(iv)}:${encoder.encodeToString(ciphertext)}"
    }

    fun decrypt(encoded: String, secretKey: SecretKey): String {
        val parts = encoded.split(":")
        require(parts.size == 2) { "Encrypted secret payload has invalid format." }
        val decoder = Base64.getDecoder()
        val iv = decoder.decode(parts[0])
        val ciphertext = decoder.decode(parts[1])
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey, GCMParameterSpec(TAG_LENGTH_BITS, iv))
        val plaintextBytes = cipher.doFinal(ciphertext)
        return String(plaintextBytes, StandardCharsets.UTF_8)
    }
}

/**
 * Hardware/TEE-backed encrypted secret storage using Android Keystore (AES-256-GCM).
 * Encrypted ciphertext + IV are stored in private SharedPreferences excluded from cloud/device backups.
 */
class AndroidKeystoreSecretStore(context: Context) : SecretStore {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @Synchronized
    override fun getGeminiApiKey(): String {
        val encoded = prefs.getString(KEY_GEMINI_API_ENC, null)?.takeIf { it.isNotBlank() } ?: return ""
        return try {
            val secretKey = getOrCreateSecretKey()
            AesGcmCrypto.decrypt(encoded, secretKey)
        } catch (_: Exception) {
            clearGeminiApiKey()
            ""
        }
    }

    @Synchronized
    override fun saveGeminiApiKey(apiKey: String) {
        val trimmed = apiKey.trim()
        if (trimmed.isEmpty()) {
            clearGeminiApiKey()
            return
        }
        val secretKey = getOrCreateSecretKey()
        val encoded = AesGcmCrypto.encrypt(trimmed, secretKey)
        prefs.edit().putString(KEY_GEMINI_API_ENC, encoded).apply()
    }

    @Synchronized
    override fun clearGeminiApiKey() {
        prefs.edit().remove(KEY_GEMINI_API_ENC).apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }

        val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "flight_logger_gemini_api_key_v1"
        private const val PREFS_NAME = "flight_logger_secure_prefs"
        private const val KEY_GEMINI_API_ENC = "gemini_api_key_enc"
    }
}
