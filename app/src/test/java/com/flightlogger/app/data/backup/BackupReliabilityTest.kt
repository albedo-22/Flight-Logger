package com.flightlogger.app.data.backup

import android.content.Context
import com.flightlogger.app.data.local.BackupPayload
import com.flightlogger.app.data.remote.GoogleDriveBackupManager
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.BackupFrequency
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.ThemeMode
import com.google.gson.Gson
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files

class BackupReliabilityTest {

    private val gson = Gson()

    private fun sampleFlight(id: Long = 1L, origin: String = "SBBH"): FlightRecord = FlightRecord(
        id = id,
        source = FlightSource.LOGBOOK_PHOTO,
        isCivRegistered = false,
        createdAtMillis = 1700000000000L,
        date = "2026-12-03",
        aircraftRegistration = "PR-AIM",
        aircraftRegistrationNormalized = "PRAIM",
        aircraftModel = "SR22",
        originIcao = origin,
        destinationIcao = "SICK",
        totalDuration = DurationValue(85, 1.4, DurationOriginFormat.DECIMAL),
        roleName = "Piloto em Comando"
    )

    private fun sampleBackupJson(flights: List<FlightRecord> = listOf(sampleFlight())): String {
        val payload = BackupPayload(
            schemaVersion = 1,
            exportedAt = "2026-12-05T09:00:00",
            settings = AppSettings(canac = "314238"),
            flights = flights
        )
        return gson.toJson(payload)
    }

    @Test
    fun contentHashIgnoresVolatileMetadataAndDetectsFlightChanges() {
        val flights = listOf(sampleFlight(1L, "SBBH"))
        val s1 = AppSettings(
            canac = "314238",
            backupFrequency = BackupFrequency.DAILY,
            lastLocalBackupAt = "04/12/2026 10:00",
            lastLocalBackupHash = "oldhash",
            lastDriveBackupStatus = "Sucesso"
        )
        val s2 = s1.copy(
            lastLocalBackupAt = "05/12/2026 12:00",
            lastLocalBackupHash = "otherhash",
            lastDriveBackupStatus = "Erro"
        )

        val h1 = BackupIntegrity.computeContentHash(flights, s1)
        val h2 = BackupIntegrity.computeContentHash(flights, s2)
        assertEquals(h1, h2)

        val h3 = BackupIntegrity.computeContentHash(listOf(sampleFlight(1L, "SITA")), s1)
        assertNotEquals(h1, h3)
    }

    @Test
    fun themeModeDefaultsToSystemIsExcludedFromBackupHashAndLegacyJsonValidatesSafely() {
        val defaultSettings = AppSettings()
        assertEquals(ThemeMode.SYSTEM, defaultSettings.themeMode)

        val flights = listOf(sampleFlight(1L, "SBBH"))
        val lightHash = BackupIntegrity.computeContentHash(flights, defaultSettings.copy(themeMode = ThemeMode.LIGHT))
        val darkHash = BackupIntegrity.computeContentHash(flights, defaultSettings.copy(themeMode = ThemeMode.DARK))
        assertEquals(lightHash, darkHash)

        // Legacy backup JSON without themeMode field must validate and handle null themeMode safely
        val legacyJson = """
            {
              "schemaVersion": 1,
              "exportedAt": "2026-12-01T10:00:00",
              "settings": {
                "canac": "314238",
                "calculationBase": "ENGINE_START_TO_CUTOFF",
                "geminiApiKey": "",
                "geminiModel": "gemini-4-hydrogen",
                "deceaApiKey": "",
                "deceaApiPass": ""
              },
              "flights": []
            }
        """.trimIndent()
        val payload = BackupIntegrity.validateBackupJson(legacyJson)
        val restoredThemeName = runCatching { payload.settings.themeMode.name }.getOrNull()
        assertEquals(ThemeMode.SYSTEM.name, restoredThemeName)

        // Explicit null themeMode in JSON must also be handled without throwing
        val nullThemeJson = legacyJson.replace("\"canac\": \"314238\",", "\"canac\": \"314238\",\n\"themeMode\": null,")
        val nullPayload = BackupIntegrity.validateBackupJson(nullThemeJson)
        val nullThemeName = runCatching { nullPayload.settings.themeMode.name }.getOrNull()
        assertEquals(null, nullThemeName)
    }

    @Test
    fun localAtomicBackupCreatesSingleVerifiedFileAndPreservesPreviousOnCorruptInput() {
        val tempDir = Files.createTempDirectory("flight_logger_backup_test").toFile()
        try {
            val manager = LocalAutoBackupManager(FakeTestContext)
            // Seed an older timestamped file to make sure single-file policy cleans it up
            File(tempDir, "flight_logger_backup_20260101_0000.json").writeText("old")

            val validJson1 = sampleBackupJson(listOf(sampleFlight(1L, "SBBH")))
            val res1 = manager.writeToDirectoryAtomically(tempDir, validJson1)
            assertEquals(LocalAutoBackupManager.FINAL_FILE_NAME, res1.fileName)

            val filesAfterFirst = tempDir.listFiles()?.map { it.name } ?: emptyList()
            assertEquals(listOf(LocalAutoBackupManager.FINAL_FILE_NAME), filesAfterFirst)

            // Corrupt input must fail BEFORE touching existing valid backup
            try {
                manager.writeToDirectoryAtomically(tempDir, "{not valid backup json")
                fail("Expected exception for corrupt backup JSON")
            } catch (_: Exception) {
                // Expected
            }

            val preservedText = manager.readFromDirectory(tempDir)
            assertEquals(validJson1, preservedText)

            // Second valid backup replaces the single file atomically
            val validJson2 = sampleBackupJson(listOf(sampleFlight(2L, "SI9J")))
            manager.writeToDirectoryAtomically(tempDir, validJson2)
            val filesAfterSecond = tempDir.listFiles()?.map { it.name } ?: emptyList()
            assertEquals(listOf(LocalAutoBackupManager.FINAL_FILE_NAME), filesAfterSecond)
            assertEquals(validJson2, manager.readFromDirectory(tempDir))
        } finally {
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun driveAtomicUploadVerifiesMd5PromotesAndDeletesPreviousBackups() = runTest {
        val json = sampleBackupJson()
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val md5 = BackupIntegrity.computeBytesMd5(bytes)
        val ops = mutableListOf<String>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val method = req.method
                val url = req.url.toString()
                ops.add("$method $url")
                val bodyJson = when {
                    method == "GET" && url.contains("/drive/v3/files?") -> {
                        """{"files":[{"id":"old_1","name":"flight_logger_backup_latest.json","modifiedTime":"2026-12-04T00:00:00Z"}]}"""
                    }
                    method == "POST" && url.contains("/upload/drive/v3/files") -> {
                        """{"id":"new_123","name":"flight_logger_backup_staging_123.json","md5Checksum":"$md5","size":"${bytes.size}","modifiedTime":"2026-12-05T09:00:00Z"}"""
                    }
                    method == "PATCH" && url.contains("/drive/v3/files/new_123") -> {
                        """{"id":"new_123","name":"flight_logger_backup_latest.json","md5Checksum":"$md5","size":"${bytes.size}","modifiedTime":"2026-12-05T09:00:01Z"}"""
                    }
                    method == "DELETE" && url.contains("/drive/v3/files/old_1") -> {
                        ""
                    }
                    else -> error("Unexpected request: $method $url")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (method == "DELETE") 204 else 200)
                    .message("OK")
                    .body(bodyJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val manager = GoogleDriveBackupManager(FakeTestContext, client)
        val result = manager.uploadBackupAtomically("token_abc", json)

        assertEquals("new_123", result.id)
        assertEquals(GoogleDriveBackupManager.FINAL_FILE_NAME, result.name)
        assertTrue(ops.any { it.startsWith("POST ") && it.contains("/upload/drive/v3/files") })
        assertTrue(ops.any { it.startsWith("PATCH ") && it.contains("/drive/v3/files/new_123") })
        assertTrue(ops.any { it.startsWith("DELETE ") && it.contains("/drive/v3/files/old_1") })
    }

    @Test
    fun driveAtomicUploadLeavesPreviousBackupIntactOnConnectionDrop() = runTest {
        val json = sampleBackupJson()
        val ops = mutableListOf<String>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val method = req.method
                val url = req.url.toString()
                ops.add("$method $url")
                if (method == "GET" && url.contains("/drive/v3/files?")) {
                    return@Interceptor Response.Builder()
                        .request(req)
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("""{"files":[{"id":"old_1","name":"flight_logger_backup_latest.json","modifiedTime":"2026-12-04T00:00:00Z"}]}""".toResponseBody("application/json".toMediaType()))
                        .build()
                }
                if (method == "POST") {
                    throw IOException("Simulated connection drop during upload")
                }
                error("Unexpected request after connection drop: $method $url")
            })
            .build()

        val manager = GoogleDriveBackupManager(FakeTestContext, client)
        try {
            manager.uploadBackupAtomically("token_abc", json)
            fail("Expected IOException on connection drop")
        } catch (_: IOException) {
            // Expected
        }

        assertTrue("Previous backup must never be deleted on failed upload", ops.none { it.startsWith("DELETE ") })
        assertTrue("No PATCH promotion may occur on failed upload", ops.none { it.startsWith("PATCH ") })
    }

    @Test
    fun driveAtomicUploadDeletesCorruptStagingAndPreservesPreviousOnMd5Mismatch() = runTest {
        val json = sampleBackupJson()
        val bytes = json.toByteArray(StandardCharsets.UTF_8)
        val ops = mutableListOf<String>()

        val client = OkHttpClient.Builder()
            .addInterceptor(Interceptor { chain ->
                val req = chain.request()
                val method = req.method
                val url = req.url.toString()
                ops.add("$method $url")
                val bodyJson = when {
                    method == "GET" && url.contains("/drive/v3/files?") -> {
                        """{"files":[{"id":"old_1","name":"flight_logger_backup_latest.json","modifiedTime":"2026-12-04T00:00:00Z"}]}"""
                    }
                    method == "POST" && url.contains("/upload/drive/v3/files") -> {
                        """{"id":"corrupt_99","name":"flight_logger_backup_staging_99.json","md5Checksum":"00000000000000000000000000000000","size":"${bytes.size}","modifiedTime":"2026-12-05T09:00:00Z"}"""
                    }
                    method == "DELETE" && url.contains("/drive/v3/files/corrupt_99") -> ""
                    else -> error("Unexpected request: $method $url")
                }
                Response.Builder()
                    .request(req)
                    .protocol(Protocol.HTTP_1_1)
                    .code(if (method == "DELETE") 204 else 200)
                    .message("OK")
                    .body(bodyJson.toResponseBody("application/json".toMediaType()))
                    .build()
            })
            .build()

        val manager = GoogleDriveBackupManager(FakeTestContext, client)
        try {
            manager.uploadBackupAtomically("token_abc", json)
            fail("Expected IOException on MD5 mismatch")
        } catch (_: IOException) {
            // Expected
        }

        assertTrue(ops.any { it.startsWith("DELETE ") && it.contains("/drive/v3/files/corrupt_99") })
        assertTrue(ops.none { it.startsWith("DELETE ") && it.contains("/drive/v3/files/old_1") })
        assertTrue(ops.none { it.startsWith("PATCH ") })
    }

    private object FakeTestContext : android.content.ContextWrapper(null)
}
