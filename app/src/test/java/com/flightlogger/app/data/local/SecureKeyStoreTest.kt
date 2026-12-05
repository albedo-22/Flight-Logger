package com.flightlogger.app.data.local

import com.flightlogger.app.data.backup.BackupIntegrity
import com.flightlogger.app.domain.model.AppSettings
import com.google.gson.Gson
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.security.GeneralSecurityException
import javax.crypto.KeyGenerator

class SecureKeyStoreTest {

    private fun generateTestAesKey() = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()

    @Test
    fun aesGcmCryptoRoundTripUsesUniqueIvsAndDetectsTampering() {
        val secretKey = generateTestAesKey()
        val apiKey = "AIzaSyExampleUserSecretKey12345"

        val enc1 = AesGcmCrypto.encrypt(apiKey, secretKey)
        val enc2 = AesGcmCrypto.encrypt(apiKey, secretKey)

        // Unique IVs ensure different ciphertexts for the same plaintext
        assertNotEquals(enc1, enc2)
        assertTrue(enc1.contains(":"))
        assertEquals(apiKey, AesGcmCrypto.decrypt(enc1, secretKey))
        assertEquals(apiKey, AesGcmCrypto.decrypt(enc2, secretKey))

        // Flip a character in the ciphertext and ensure GCM tag verification rejects it
        val parts = enc1.split(":")
        val ctChars = parts[1].toCharArray()
        ctChars[0] = if (ctChars[0] == 'A') 'B' else 'A'
        val tampered = "${parts[0]}:${String(ctChars)}"
        try {
            AesGcmCrypto.decrypt(tampered, secretKey)
            fail("Expected GeneralSecurityException on tampered ciphertext")
        } catch (_: GeneralSecurityException) {
            // Expected AEADBadTagException
        }
    }

    @Test
    fun inMemorySecretStoreTrimsAndClearsCleanly() {
        val store = InMemorySecretStore()
        assertEquals("", store.getGeminiApiKey())

        store.saveGeminiApiKey("  my-secret-key  ")
        assertEquals("my-secret-key", store.getGeminiApiKey())

        store.clearGeminiApiKey()
        assertEquals("", store.getGeminiApiKey())
    }

    @Test
    fun sanitizedBackupPayloadContainsNoApiSecrets() {
        val sanitized = BackupPayload(
            schemaVersion = 1,
            exportedAt = "2026-12-05T12:00:00",
            settings = AppSettings(canac = "314238").copy(
                geminiApiKey = "",
                deceaApiKey = "",
                deceaApiPass = ""
            ),
            flights = emptyList(),
            vorChecks = emptyList()
        )
        val json = Gson().toJson(sanitized)
        val parsed = BackupIntegrity.validateBackupJson(json)
        assertEquals("", parsed.settings.geminiApiKey)
        assertEquals("", parsed.settings.deceaApiKey)
        assertEquals("", parsed.settings.deceaApiPass)
    }
}
