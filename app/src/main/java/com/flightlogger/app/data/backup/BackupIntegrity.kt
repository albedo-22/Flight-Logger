package com.flightlogger.app.data.backup

import com.flightlogger.app.data.local.BackupPayload
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.FlightRecord
import com.google.gson.Gson
import java.nio.charset.StandardCharsets
import java.security.MessageDigest

object BackupIntegrity {

    private val gson = Gson()

    private data class StableSettingsSnapshot(
        val canac: String,
        val calculationBase: String,
        val geminiApiKey: String,
        val geminiModel: String,
        val deceaApiKey: String,
        val deceaApiPass: String
    )

    private data class ContentSnapshot(
        val settings: StableSettingsSnapshot,
        val flights: List<FlightRecord>
    )

    fun computeBytesMd5(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("MD5").digest(bytes)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun computeContentHash(flights: List<FlightRecord>, settings: AppSettings): String {
        val snapshot = ContentSnapshot(
            settings = StableSettingsSnapshot(
                canac = settings.canac.trim(),
                calculationBase = settings.calculationBase.name,
                geminiApiKey = settings.geminiApiKey.trim(),
                geminiModel = settings.geminiModel.trim(),
                deceaApiKey = settings.deceaApiKey.trim(),
                deceaApiPass = settings.deceaApiPass.trim()
            ),
            flights = flights.sortedBy { it.id }
        )
        val canonicalJson = gson.toJson(snapshot)
        return computeBytesMd5(canonicalJson.toByteArray(StandardCharsets.UTF_8))
    }

    fun validateBackupJson(json: String): BackupPayload {
        if (json.isBlank()) {
            throw IllegalArgumentException("Arquivo de backup vazio.")
        }
        val payload = gson.fromJson(json, BackupPayload::class.java)
            ?: throw IllegalArgumentException("Estrutura JSON de backup inválida.")
        if (payload.schemaVersion < 1) {
            throw IllegalArgumentException("Versão de schema de backup inválida: ${payload.schemaVersion}")
        }
        return payload
    }
}
