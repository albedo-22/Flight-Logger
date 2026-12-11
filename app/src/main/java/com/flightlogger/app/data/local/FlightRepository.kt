package com.flightlogger.app.data.local

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.flightlogger.app.BuildConfig
import com.flightlogger.app.data.backup.BackupIntegrity
import com.flightlogger.app.domain.logic.DuplicateDetector
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.BackupFrequency
import com.flightlogger.app.domain.model.BackupNetworkPolicy
import com.flightlogger.app.domain.model.CalculationBase
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightRule
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import com.flightlogger.app.domain.model.RuleTransition
import com.flightlogger.app.domain.model.ThemeMode
import com.flightlogger.app.domain.model.VorCheckRecord
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import java.util.Locale

data class DeceaCachedAerodrome(
    val icao: String,
    val dateIso: String,
    val sunriseUtc: String?,
    val sunsetUtc: String?,
    val lat: Double?,
    val lng: Double?
)

data class BackupPayload(
    val schemaVersion: Int = 1,
    val exportedAt: String,
    val settings: AppSettings,
    val flights: List<FlightRecord>,
    val vorChecks: List<VorCheckRecord>? = null
)

class FlightRepository(
    private val dbHelper: FlightDatabaseHelper,
    private val secretStore: SecretStore = InMemorySecretStore()
) {

    private val gson = Gson()
    private val transitionsType = object : TypeToken<List<RuleTransition>>() {}.type

    private val _flights = MutableStateFlow<List<FlightRecord>>(emptyList())
    val flights: StateFlow<List<FlightRecord>> = _flights.asStateFlow()

    private val _vorChecks = MutableStateFlow<List<VorCheckRecord>>(emptyList())
    val vorChecks: StateFlow<List<VorCheckRecord>> = _vorChecks.asStateFlow()

    private val _settings = MutableStateFlow(defaultSettings())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    suspend fun initialize() = withContext(Dispatchers.IO) {
        ensureDefaultSettingsSeeded()
        reloadAllInternal()
    }

    private fun defaultSettings(): AppSettings = AppSettings(
        canac = "",
        calculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
        themeMode = ThemeMode.SYSTEM,
        geminiApiKey = "",
        geminiModel = BuildConfig.DEFAULT_GEMINI_MODEL,
        deceaApiKey = BuildConfig.DEFAULT_DECEA_API_KEY,
        deceaApiPass = BuildConfig.DEFAULT_DECEA_API_PASS,
        googleAccountEmail = null
    )

    private fun ensureDefaultSettingsSeeded() {
        val db = dbHelper.writableDatabase
        val defaults = mapOf(
            KEY_CALC_BASE to CalculationBase.ENGINE_START_TO_CUTOFF.name,
            KEY_THEME_MODE to ThemeMode.SYSTEM.name,
            KEY_GEMINI_MODEL to BuildConfig.DEFAULT_GEMINI_MODEL
        )
        db.beginTransaction()
        try {
            defaults.forEach { (k, v) ->
                db.execSQL(
                    "INSERT OR IGNORE INTO ${FlightDatabaseHelper.TABLE_SETTINGS}(setting_key, setting_value) VALUES(?, ?)",
                    arrayOf(k, v)
                )
            }
            // Purge any legacy plaintext API credentials from SQLite
            db.delete(
                FlightDatabaseHelper.TABLE_SETTINGS,
                "setting_key IN (?, ?, ?)",
                arrayOf(KEY_GEMINI_KEY, KEY_DECEA_KEY, KEY_DECEA_PASS)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    private fun reloadAllInternal() {
        _settings.value = readSettingsInternal()
        _flights.value = readAllFlightsInternal()
        _vorChecks.value = readAllVorChecksInternal()
    }

    private fun readSettingsInternal(): AppSettings {
        val db = dbHelper.readableDatabase
        val map = mutableMapOf<String, String>()
        db.rawQuery("SELECT setting_key, setting_value FROM ${FlightDatabaseHelper.TABLE_SETTINGS}", null).use { c ->
            while (c.moveToNext()) {
                map[c.getString(0)] = c.getString(1)
            }
        }
        val baseName = map[KEY_CALC_BASE] ?: CalculationBase.ENGINE_START_TO_CUTOFF.name
        val base = runCatching { CalculationBase.valueOf(baseName) }
            .getOrDefault(CalculationBase.ENGINE_START_TO_CUTOFF)
        val themeMode = runCatching { ThemeMode.valueOf(map[KEY_THEME_MODE] ?: "") }
            .getOrDefault(ThemeMode.SYSTEM)
        val freq = runCatching { BackupFrequency.valueOf(map[KEY_BACKUP_FREQ] ?: "") }
            .getOrDefault(BackupFrequency.DISABLED)
        val netPolicy = runCatching { BackupNetworkPolicy.valueOf(map[KEY_BACKUP_NETWORK] ?: "") }
            .getOrDefault(BackupNetworkPolicy.WIFI_ONLY)

        return AppSettings(
            canac = map[KEY_CANAC].orEmpty(),
            calculationBase = base,
            themeMode = themeMode,
            geminiApiKey = secretStore.getGeminiApiKey(),
            geminiModel = map[KEY_GEMINI_MODEL]?.takeIf { it.isNotBlank() } ?: BuildConfig.DEFAULT_GEMINI_MODEL,
            deceaApiKey = BuildConfig.DEFAULT_DECEA_API_KEY,
            deceaApiPass = BuildConfig.DEFAULT_DECEA_API_PASS,
            googleAccountEmail = map[KEY_GOOGLE_EMAIL]?.takeIf { it.isNotBlank() },
            backupFrequency = freq,
            backupNetworkPolicy = netPolicy,
            autoBackupLocalEnabled = map[KEY_AUTO_LOCAL_ENABLED]?.toBooleanStrictOrNull() ?: true,
            autoBackupDriveEnabled = map[KEY_AUTO_DRIVE_ENABLED]?.toBooleanStrictOrNull() ?: true,
            localBackupFolderUri = map[KEY_LOCAL_BACKUP_URI]?.takeIf { it.isNotBlank() },
            localBackupFolderDisplayName = map[KEY_LOCAL_BACKUP_NAME]?.takeIf { it.isNotBlank() },
            lastLocalBackupAt = map[KEY_LAST_LOCAL_AT]?.takeIf { it.isNotBlank() },
            lastLocalBackupHash = map[KEY_LAST_LOCAL_HASH]?.takeIf { it.isNotBlank() },
            lastLocalBackupStatus = map[KEY_LAST_LOCAL_STATUS]?.takeIf { it.isNotBlank() },
            lastDriveBackupAt = map[KEY_LAST_DRIVE_AT]?.takeIf { it.isNotBlank() },
            lastDriveBackupHash = map[KEY_LAST_DRIVE_HASH]?.takeIf { it.isNotBlank() },
            lastDriveBackupStatus = map[KEY_LAST_DRIVE_STATUS]?.takeIf { it.isNotBlank() },
            vorAlertDaysBefore = map[KEY_VOR_ALERT_DAYS]?.toIntOrNull()?.coerceIn(1, 30) ?: 5,
            maintenanceAlertHoursThreshold = map[KEY_MAINT_ALERT_HOURS]?.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 10.0,
            fuelAvgWindowDays = map[KEY_FUEL_AVG_DAYS]?.toIntOrNull()?.coerceIn(1, 3650) ?: 30,
            mutedAircraftRegistrations = map[KEY_MUTED_AIRCRAFT]
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                ?.toSet()
                ?: emptySet(),
            lastAircraftAlertDateIso = map[KEY_LAST_AIRCRAFT_ALERT_DATE]?.takeIf { it.isNotBlank() }
        )
    }

    suspend fun saveSettings(newSettings: AppSettings) = withContext(Dispatchers.IO) {
        secretStore.saveGeminiApiKey(newSettings.geminiApiKey.trim())
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            putSetting(db, KEY_CANAC, newSettings.canac.trim())
            putSetting(db, KEY_CALC_BASE, newSettings.calculationBase.name)
            putSetting(db, KEY_THEME_MODE, newSettings.themeMode.name)
            putSetting(db, KEY_GEMINI_MODEL, newSettings.geminiModel.trim().ifEmpty { BuildConfig.DEFAULT_GEMINI_MODEL })
            putSetting(db, KEY_GOOGLE_EMAIL, newSettings.googleAccountEmail.orEmpty())
            putSetting(db, KEY_BACKUP_FREQ, newSettings.backupFrequency.name)
            putSetting(db, KEY_BACKUP_NETWORK, newSettings.backupNetworkPolicy.name)
            putSetting(db, KEY_AUTO_LOCAL_ENABLED, newSettings.autoBackupLocalEnabled.toString())
            putSetting(db, KEY_AUTO_DRIVE_ENABLED, newSettings.autoBackupDriveEnabled.toString())
            putSetting(db, KEY_LOCAL_BACKUP_URI, newSettings.localBackupFolderUri.orEmpty())
            putSetting(db, KEY_LOCAL_BACKUP_NAME, newSettings.localBackupFolderDisplayName.orEmpty())
            putSetting(db, KEY_LAST_LOCAL_AT, newSettings.lastLocalBackupAt.orEmpty())
            putSetting(db, KEY_LAST_LOCAL_HASH, newSettings.lastLocalBackupHash.orEmpty())
            putSetting(db, KEY_LAST_LOCAL_STATUS, newSettings.lastLocalBackupStatus.orEmpty())
            putSetting(db, KEY_LAST_DRIVE_AT, newSettings.lastDriveBackupAt.orEmpty())
            putSetting(db, KEY_LAST_DRIVE_HASH, newSettings.lastDriveBackupHash.orEmpty())
            putSetting(db, KEY_LAST_DRIVE_STATUS, newSettings.lastDriveBackupStatus.orEmpty())
            putSetting(db, KEY_VOR_ALERT_DAYS, newSettings.vorAlertDaysBefore.coerceIn(1, 30).toString())
            putSetting(db, KEY_MAINT_ALERT_HOURS, newSettings.maintenanceAlertHoursThreshold.coerceAtLeast(0.0).toString())
            putSetting(db, KEY_FUEL_AVG_DAYS, newSettings.fuelAvgWindowDays.coerceIn(1, 3650).toString())
            putSetting(db, KEY_MUTED_AIRCRAFT, newSettings.mutedAircraftRegistrations.sorted().joinToString(","))
            putSetting(db, KEY_LAST_AIRCRAFT_ALERT_DATE, newSettings.lastAircraftAlertDateIso.orEmpty())
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _settings.value = readSettingsInternal()
    }

    suspend fun updateThemeMode(themeMode: ThemeMode) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        putSetting(db, KEY_THEME_MODE, themeMode.name)
        _settings.value = _settings.value.copy(themeMode = themeMode)
    }

    suspend fun toggleMuteAircraft(regNormalized: String) = withContext(Dispatchers.IO) {
        val current = _settings.value
        val nextSet = current.mutedAircraftRegistrations.toMutableSet().apply {
            if (!add(regNormalized)) remove(regNormalized)
        }
        val db = dbHelper.writableDatabase
        putSetting(db, KEY_MUTED_AIRCRAFT, nextSet.sorted().joinToString(","))
        _settings.value = current.copy(mutedAircraftRegistrations = nextSet)
    }

    suspend fun updateLastAircraftAlertDate(dateIso: String) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        putSetting(db, KEY_LAST_AIRCRAFT_ALERT_DATE, dateIso)
        _settings.value = _settings.value.copy(lastAircraftAlertDateIso = dateIso.takeIf { it.isNotBlank() })
    }

    suspend fun upsertVorCheck(record: VorCheckRecord) = withContext(Dispatchers.IO) {
        val regNorm = DuplicateDetector.normalizeRegistration(record.aircraftRegistration)
        val clean = record.copy(
            aircraftRegistration = record.aircraftRegistration.trim().uppercase(Locale.US),
            aircraftRegistrationNormalized = regNorm
        )
        val db = dbHelper.writableDatabase
        val cv = toVorContentValues(clean)
        val existingId = db.rawQuery(
            "SELECT id FROM ${FlightDatabaseHelper.TABLE_VOR_CHECKS} WHERE aircraft_reg_norm = ? AND check_date = ? LIMIT 1",
            arrayOf(clean.aircraftRegistrationNormalized, clean.checkDate)
        ).use { c -> if (c.moveToFirst()) c.getLong(0) else null }

        if (existingId != null) {
            db.update(FlightDatabaseHelper.TABLE_VOR_CHECKS, cv, "id = ?", arrayOf(existingId.toString()))
        } else {
            db.insert(FlightDatabaseHelper.TABLE_VOR_CHECKS, null, cv)
        }
        _vorChecks.value = readAllVorChecksInternal()
    }

    suspend fun updateBackupMetadata(
        localAt: String? = null,
        localHash: String? = null,
        localStatus: String? = null,
        driveAt: String? = null,
        driveHash: String? = null,
        driveStatus: String? = null
    ) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            localAt?.let { putSetting(db, KEY_LAST_LOCAL_AT, it) }
            localHash?.let { putSetting(db, KEY_LAST_LOCAL_HASH, it) }
            localStatus?.let { putSetting(db, KEY_LAST_LOCAL_STATUS, it) }
            driveAt?.let { putSetting(db, KEY_LAST_DRIVE_AT, it) }
            driveHash?.let { putSetting(db, KEY_LAST_DRIVE_HASH, it) }
            driveStatus?.let { putSetting(db, KEY_LAST_DRIVE_STATUS, it) }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        val current = _settings.value
        _settings.value = current.copy(
            lastLocalBackupAt = localAt?.takeIf { it.isNotBlank() } ?: if (localAt != null) null else current.lastLocalBackupAt,
            lastLocalBackupHash = localHash?.takeIf { it.isNotBlank() } ?: if (localHash != null) null else current.lastLocalBackupHash,
            lastLocalBackupStatus = localStatus?.takeIf { it.isNotBlank() } ?: if (localStatus != null) null else current.lastLocalBackupStatus,
            lastDriveBackupAt = driveAt?.takeIf { it.isNotBlank() } ?: if (driveAt != null) null else current.lastDriveBackupAt,
            lastDriveBackupHash = driveHash?.takeIf { it.isNotBlank() } ?: if (driveHash != null) null else current.lastDriveBackupHash,
            lastDriveBackupStatus = driveStatus?.takeIf { it.isNotBlank() } ?: if (driveStatus != null) null else current.lastDriveBackupStatus
        )
    }

    private fun putSetting(db: SQLiteDatabase, key: String, value: String) {
        val cv = ContentValues().apply {
            put("setting_key", key)
            put("setting_value", value)
        }
        db.insertWithOnConflict(FlightDatabaseHelper.TABLE_SETTINGS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    data class CivReconciliationApplyResult(
        val deletedCount: Int,
        val mergedCount: Int,
        val insertedCount: Int
    )

    suspend fun applyCivReconciliation(
        deleteIds: List<Long>,
        updateMergedRecords: List<FlightRecord>,
        insertRecords: List<FlightRecord>
    ): CivReconciliationApplyResult = withContext(Dispatchers.IO) {
        if (_settings.value.canac.isBlank()) {
            throw IllegalStateException("Configure seu CANAC antes de importar voos da CIV.")
        }
        val db = dbHelper.writableDatabase
        var deletedCount = 0
        var mergedCount = 0
        var insertedCount = 0
        db.beginTransaction()
        try {
            for (id in deleteIds.distinct()) {
                deletedCount += db.delete(
                    FlightDatabaseHelper.TABLE_FLIGHTS,
                    "id = ?",
                    arrayOf(id.toString())
                )
            }
            for (merged in updateMergedRecords) {
                val normalized = merged.copy(
                    aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(merged.aircraftRegistration)
                )
                val rows = db.update(
                    FlightDatabaseHelper.TABLE_FLIGHTS,
                    toContentValues(normalized),
                    "id = ?",
                    arrayOf(merged.id.toString())
                )
                if (rows > 0) mergedCount++
            }
            for (record in insertRecords) {
                val normalized = record.copy(
                    id = 0L,
                    aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(record.aircraftRegistration)
                )
                val newId = db.insert(FlightDatabaseHelper.TABLE_FLIGHTS, null, toContentValues(normalized))
                if (newId > 0) insertedCount++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _flights.value = readAllFlightsInternal()
        CivReconciliationApplyResult(
            deletedCount = deletedCount,
            mergedCount = mergedCount,
            insertedCount = insertedCount
        )
    }

    suspend fun updateFlight(record: FlightRecord) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val existing = getFlightByIdInternal(db, record.id)
            ?: throw IllegalArgumentException("Voo não encontrado.")
        if (existing.isCivRegistered) {
            throw IllegalStateException("Voos cadastrados na CIV são imutáveis e não podem ser editados.")
        }
        val normalized = record.copy(
            aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(record.aircraftRegistration)
        )
        db.update(
            FlightDatabaseHelper.TABLE_FLIGHTS,
            toContentValues(normalized),
            "id = ?",
            arrayOf(record.id.toString())
        )
        _flights.value = readAllFlightsInternal()
    }

    suspend fun deleteFlight(id: Long) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val existing = getFlightByIdInternal(db, id)
            ?: throw IllegalArgumentException("Voo não encontrado.")
        if (existing.isCivRegistered) {
            throw IllegalStateException("Voos cadastrados na CIV não podem ser excluídos.")
        }
        db.delete(FlightDatabaseHelper.TABLE_FLIGHTS, "id = ?", arrayOf(id.toString()))
        _flights.value = readAllFlightsInternal()
    }

    suspend fun deleteAllCivImports(): Int = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val deleted = db.delete(
            FlightDatabaseHelper.TABLE_FLIGHTS,
            "source = ?",
            arrayOf(FlightSource.CIV_IMPORT.name)
        )
        _flights.value = readAllFlightsInternal()
        deleted
    }

    suspend fun markAsCivRegistered(id: Long) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val existing = getFlightByIdInternal(db, id)
            ?: throw IllegalArgumentException("Voo não encontrado.")
        if (existing.isCivRegistered) return@withContext
        val nowStr = FlightTimeCalculator.formatNowBrDateTime()
        val cv = ContentValues().apply {
            put("is_civ_registered", 1)
            put("civ_registered_at", nowStr)
        }
        db.update(FlightDatabaseHelper.TABLE_FLIGHTS, cv, "id = ?", arrayOf(id.toString()))
        _flights.value = readAllFlightsInternal()
    }

    data class ReviewApplyResult(
        val insertedCount: Int,
        val enrichedCount: Int,
        val updatedCount: Int
    )

    suspend fun applyReviewActions(
        toInsert: List<FlightRecord>,
        toEnrich: List<Pair<Long, LogbookEnrichmentPatch>>,
        toUpdate: List<FlightRecord> = emptyList()
    ): ReviewApplyResult = withContext(Dispatchers.IO) {
        if (toInsert.isNotEmpty() && _settings.value.canac.isBlank()) {
            throw IllegalStateException("Configure seu CANAC antes de inserir voos.")
        }
        val db = dbHelper.writableDatabase
        var insertedCount = 0
        var enrichedCount = 0
        var updatedCount = 0
        db.beginTransaction()
        try {
            for (record in toInsert) {
                val normalized = record.copy(
                    aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(record.aircraftRegistration)
                )
                val id = db.insert(FlightDatabaseHelper.TABLE_FLIGHTS, null, toContentValues(normalized))
                if (id > 0) insertedCount++
            }
            for ((flightId, patch) in toEnrich) {
                val existing = getFlightByIdInternal(db, flightId) ?: continue
                val rows = db.update(
                    FlightDatabaseHelper.TABLE_FLIGHTS,
                    toEnrichmentContentValues(patch),
                    "id = ?",
                    arrayOf(existing.id.toString())
                )
                if (rows > 0) enrichedCount++
            }
            for (record in toUpdate) {
                val existing = getFlightByIdInternal(db, record.id) ?: continue
                if (existing.isCivRegistered) continue
                val normalized = record.copy(
                    aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(record.aircraftRegistration)
                )
                val rows = db.update(
                    FlightDatabaseHelper.TABLE_FLIGHTS,
                    toContentValues(normalized),
                    "id = ?",
                    arrayOf(existing.id.toString())
                )
                if (rows > 0) updatedCount++
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _flights.value = readAllFlightsInternal()
        ReviewApplyResult(
            insertedCount = insertedCount,
            enrichedCount = enrichedCount,
            updatedCount = updatedCount
        )
    }

    private fun toEnrichmentContentValues(patch: LogbookEnrichmentPatch): ContentValues =
        ContentValues().apply {
            put("engine_start_utc", patch.engineStartUtc?.takeIf { it.isNotBlank() })
            put("takeoff_utc", patch.takeoffUtc?.takeIf { it.isNotBlank() })
            put("landing_utc", patch.landingUtc?.takeIf { it.isNotBlank() })
            put("engine_cutoff_utc", patch.engineCutoffUtc?.takeIf { it.isNotBlank() })
            put("fuel_total", patch.fuelTotal?.takeIf { it.isNotBlank() })
            patch.pob?.let { put("pob", it) } ?: putNull("pob")
            put("cargo", patch.cargo?.takeIf { it.isNotBlank() })
            patch.cycles?.let { put("cycles", it) } ?: putNull("cycles")
            put("natureza", patch.natureza?.takeIf { it.isNotBlank() })
            put("pilot_canac", patch.pilotCanac?.takeIf { it.isNotBlank() })
            put("aircraft_manufacturer", patch.aircraftManufacturer?.takeIf { it.isNotBlank() })
            put("aircraft_serial", patch.aircraftSerialNumber?.takeIf { it.isNotBlank() })
            put("aircraft_category", patch.aircraftCategory?.takeIf { it.isNotBlank() })
            put("logbook_number", patch.logbookNumber?.takeIf { it.isNotBlank() })
            put("logbook_page", patch.logbookPageNumber?.takeIf { it.isNotBlank() })
            patch.logbookLineNumber?.let { put("logbook_line_number", it) } ?: putNull("logbook_line_number")
            put("maint_next_type", patch.maintenanceNextType?.takeIf { it.isNotBlank() })
            patch.maintenanceNextAtHours?.let { put("maint_next_at_hours", it) } ?: putNull("maint_next_at_hours")
            patch.maintenanceRemainingHours?.let { put("maint_remaining_hours", it) } ?: putNull("maint_remaining_hours")
            put("occurrences_note", patch.occurrencesNote?.takeIf { it.isNotBlank() })
            put("photo_uri", patch.photoUri?.takeIf { it.isNotBlank() })
        }

    suspend fun getCachedDecea(icao: String, dateIso: String): DeceaCachedAerodrome? =
        withContext(Dispatchers.IO) {
            val db = dbHelper.readableDatabase
            db.rawQuery(
                "SELECT icao, date_iso, sunrise_utc, sunset_utc, lat, lng FROM ${FlightDatabaseHelper.TABLE_DECEA_CACHE} WHERE icao = ? AND date_iso = ?",
                arrayOf(icao.uppercase(Locale.US), dateIso)
            ).use { c ->
                if (!c.moveToFirst()) return@withContext null
                DeceaCachedAerodrome(
                    icao = c.getString(0),
                    dateIso = c.getString(1),
                    sunriseUtc = c.getStringOrNull(2),
                    sunsetUtc = c.getStringOrNull(3),
                    lat = c.getDoubleOrNull(4),
                    lng = c.getDoubleOrNull(5)
                )
            }
        }

    suspend fun saveDeceaCache(entry: DeceaCachedAerodrome) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        val cv = ContentValues().apply {
            put("icao", entry.icao.uppercase(Locale.US))
            put("date_iso", entry.dateIso)
            put("sunrise_utc", entry.sunriseUtc)
            put("sunset_utc", entry.sunsetUtc)
            entry.lat?.let { put("lat", it) } ?: putNull("lat")
            entry.lng?.let { put("lng", it) } ?: putNull("lng")
            put("updated_at", System.currentTimeMillis())
        }
        db.insertWithOnConflict(
            FlightDatabaseHelper.TABLE_DECEA_CACHE,
            null,
            cv,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    suspend fun exportBackupJson(): String = withContext(Dispatchers.IO) {
        val sanitizedSettings = readSettingsInternal().copy(
            geminiApiKey = "",
            deceaApiKey = "",
            deceaApiPass = ""
        )
        val payload = BackupPayload(
            schemaVersion = 1,
            exportedAt = LocalDateTime.now().toString(),
            settings = sanitizedSettings,
            flights = readAllFlightsInternal(),
            vorChecks = readAllVorChecksInternal()
        )
        gson.toJson(payload)
    }

    suspend fun restoreBackupJson(json: String): Int = withContext(Dispatchers.IO) {
        val payload = BackupIntegrity.validateBackupJson(json)
        val db = dbHelper.writableDatabase
        db.beginTransaction()
        try {
            db.delete(FlightDatabaseHelper.TABLE_FLIGHTS, null, null)
            for (flight in payload.flights) {
                val clean = flight.copy(
                    id = 0L,
                    aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(flight.aircraftRegistration)
                )
                db.insert(FlightDatabaseHelper.TABLE_FLIGHTS, null, toContentValues(clean))
            }
            payload.vorChecks?.let { checks ->
                db.delete(FlightDatabaseHelper.TABLE_VOR_CHECKS, null, null)
                for (check in checks) {
                    db.insert(FlightDatabaseHelper.TABLE_VOR_CHECKS, null, toVorContentValues(check))
                }
            }
            putSetting(db, KEY_CANAC, payload.settings.canac)
            putSetting(db, KEY_CALC_BASE, payload.settings.calculationBase.name)
            val restoredThemeName = runCatching { payload.settings.themeMode.name }.getOrNull()
            if (!restoredThemeName.isNullOrBlank()) {
                putSetting(db, KEY_THEME_MODE, restoredThemeName)
            }
            putSetting(
                db,
                KEY_FUEL_AVG_DAYS,
                (payload.settings.fuelAvgWindowDays.takeIf { it > 0 } ?: 30).coerceIn(1, 3650).toString()
            )
            if (payload.settings.geminiModel.isNotBlank()) {
                putSetting(db, KEY_GEMINI_MODEL, payload.settings.geminiModel)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        reloadAllInternal()
        payload.flights.size
    }

    private fun readAllVorChecksInternal(): List<VorCheckRecord> {
        val db = dbHelper.readableDatabase
        val list = mutableListOf<VorCheckRecord>()
        db.rawQuery(
            "SELECT id, aircraft_reg, aircraft_reg_norm, check_date, expiration_date, is_approved_ifr, details, created_at_millis FROM ${FlightDatabaseHelper.TABLE_VOR_CHECKS} ORDER BY check_date DESC, id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(
                    VorCheckRecord(
                        id = c.getLong(0),
                        aircraftRegistration = c.getString(1),
                        aircraftRegistrationNormalized = c.getString(2),
                        checkDate = c.getString(3),
                        expirationDate = c.getString(4),
                        isApprovedForIfr = c.getInt(5) == 1,
                        details = c.getStringOrNull(6),
                        createdAtMillis = c.getLong(7)
                    )
                )
            }
        }
        return list
    }

    private fun toVorContentValues(record: VorCheckRecord): ContentValues = ContentValues().apply {
        put("aircraft_reg", record.aircraftRegistration)
        put("aircraft_reg_norm", DuplicateDetector.normalizeRegistration(record.aircraftRegistration))
        put("check_date", record.checkDate)
        put("expiration_date", record.expirationDate)
        put("is_approved_ifr", if (record.isApprovedForIfr) 1 else 0)
        put("details", record.details?.takeIf { it.isNotBlank() })
        put("created_at_millis", record.createdAtMillis)
    }

    private fun readAllFlightsInternal(): List<FlightRecord> {
        val db = dbHelper.readableDatabase
        val list = mutableListOf<FlightRecord>()
        db.rawQuery(
            "SELECT * FROM ${FlightDatabaseHelper.TABLE_FLIGHTS} ORDER BY flight_date DESC, COALESCE(engine_start_utc, '00:00') DESC, id DESC",
            null
        ).use { c ->
            if (c.moveToFirst()) {
                val cols = FlightCursorColumns(c)
                do {
                    list.add(fromCursor(c, cols))
                } while (c.moveToNext())
            }
        }
        return list
    }

    private fun getFlightByIdInternal(db: SQLiteDatabase, id: Long): FlightRecord? {
        db.rawQuery(
            "SELECT * FROM ${FlightDatabaseHelper.TABLE_FLIGHTS} WHERE id = ?",
            arrayOf(id.toString())
        ).use { c ->
            return if (c.moveToFirst()) fromCursor(c, FlightCursorColumns(c)) else null
        }
    }

    private fun toContentValues(f: FlightRecord): ContentValues = ContentValues().apply {
        put("source", f.source.name)
        put("is_civ_registered", if (f.isCivRegistered) 1 else 0)
        put("created_at_millis", f.createdAtMillis)
        put("civ_registered_at", f.civRegisteredAt)
        put("flight_date", f.date)
        put("aircraft_reg", f.aircraftRegistration)
        put("aircraft_reg_norm", f.aircraftRegistrationNormalized)
        put("aircraft_model", f.aircraftModel)
        put("aircraft_manufacturer", f.aircraftManufacturer)
        put("aircraft_serial", f.aircraftSerialNumber)
        put("aircraft_category", f.aircraftCategory)
        put("habilitacao", f.habilitacao)
        put("logbook_number", f.logbookNumber)
        put("logbook_page", f.logbookPageNumber)
        f.logbookLineNumber?.let { put("logbook_line_number", it) } ?: putNull("logbook_line_number")
        put("natureza", f.natureza)
        put("tpx", f.tpx)
        put("experimental", f.experimental)
        put("origin_icao", f.originIcao)
        put("destination_icao", f.destinationIcao)
        put("engine_start_utc", f.engineStartUtc)
        put("takeoff_utc", f.takeoffUtc)
        put("landing_utc", f.landingUtc)
        put("engine_cutoff_utc", f.engineCutoffUtc)

        putDuration("day", f.dayDuration)
        putDuration("night", f.nightDuration)
        putDuration("vfr", f.vfrDuration)
        putDuration("ifr_real", f.ifrRealDuration)
        putDuration("ifr_hood", f.ifrHoodDuration)
        putDuration("total", f.totalDuration)
        putDuration("nav", f.navigationDuration)
        putDuration("sim", f.simulatorDuration)

        put("role_name", f.roleName)
        put("pilot_canac", f.pilotCanac)
        put("is_other_canac_flight", if (f.isOtherCanacFlight) 1 else 0)
        put("participating_pilot", f.participatingPilot)
        put("landings", f.landings)
        f.cycles?.let { put("cycles", it) } ?: putNull("cycles")
        put("fuel_total", f.fuelTotal)
        f.pob?.let { put("pob", it) } ?: putNull("pob")
        put("cargo", f.cargo)
        f.navigationMiles?.let { put("nav_miles", it) } ?: putNull("nav_miles")
        put("observations", f.observations)
        put("occurrences_note", f.occurrencesNote)
        put("initial_rule", f.initialRule.name)
        put("rule_transitions_json", gson.toJson(f.ruleTransitions))
        put("maint_next_type", f.maintenanceNextType)
        f.maintenanceNextAtHours?.let { put("maint_next_at_hours", it) } ?: putNull("maint_next_at_hours")
        f.maintenanceRemainingHours?.let { put("maint_remaining_hours", it) } ?: putNull("maint_remaining_hours")
        put("photo_uri", f.photoUri)
    }

    private fun ContentValues.putDuration(prefix: String, d: DurationValue) {
        d.minutes?.let { put("${prefix}_minutes", it) } ?: putNull("${prefix}_minutes")
        d.originalDecimal?.let { put("${prefix}_decimal", it) } ?: putNull("${prefix}_decimal")
        put("${prefix}_origin_format", d.originFormat.name)
    }

    private class FlightCursorColumns(c: Cursor) {
        val id = c.getColumnIndexOrThrow("id")
        val source = c.getColumnIndexOrThrow("source")
        val isCivRegistered = c.getColumnIndexOrThrow("is_civ_registered")
        val createdAtMillis = c.getColumnIndexOrThrow("created_at_millis")
        val civRegisteredAt = c.getColumnIndexOrThrow("civ_registered_at")
        val flightDate = c.getColumnIndexOrThrow("flight_date")
        val aircraftReg = c.getColumnIndexOrThrow("aircraft_reg")
        val aircraftRegNorm = c.getColumnIndexOrThrow("aircraft_reg_norm")
        val aircraftModel = c.getColumnIndexOrThrow("aircraft_model")
        val aircraftManufacturer = c.getColumnIndexOrThrow("aircraft_manufacturer")
        val aircraftSerial = c.getColumnIndexOrThrow("aircraft_serial")
        val aircraftCategory = c.getColumnIndexOrThrow("aircraft_category")
        val habilitacao = c.getColumnIndexOrThrow("habilitacao")
        val logbookNumber = c.getColumnIndexOrThrow("logbook_number")
        val logbookPage = c.getColumnIndexOrThrow("logbook_page")
        val logbookLineNumber = c.getColumnIndexOrThrow("logbook_line_number")
        val natureza = c.getColumnIndexOrThrow("natureza")
        val tpx = c.getColumnIndexOrThrow("tpx")
        val experimental = c.getColumnIndexOrThrow("experimental")
        val originIcao = c.getColumnIndexOrThrow("origin_icao")
        val destinationIcao = c.getColumnIndexOrThrow("destination_icao")
        val engineStartUtc = c.getColumnIndexOrThrow("engine_start_utc")
        val takeoffUtc = c.getColumnIndexOrThrow("takeoff_utc")
        val landingUtc = c.getColumnIndexOrThrow("landing_utc")
        val engineCutoffUtc = c.getColumnIndexOrThrow("engine_cutoff_utc")
        val dayMinutes = c.getColumnIndexOrThrow("day_minutes")
        val dayDecimal = c.getColumnIndexOrThrow("day_decimal")
        val dayOriginFormat = c.getColumnIndexOrThrow("day_origin_format")
        val nightMinutes = c.getColumnIndexOrThrow("night_minutes")
        val nightDecimal = c.getColumnIndexOrThrow("night_decimal")
        val nightOriginFormat = c.getColumnIndexOrThrow("night_origin_format")
        val vfrMinutes = c.getColumnIndexOrThrow("vfr_minutes")
        val vfrDecimal = c.getColumnIndexOrThrow("vfr_decimal")
        val vfrOriginFormat = c.getColumnIndexOrThrow("vfr_origin_format")
        val ifrRealMinutes = c.getColumnIndexOrThrow("ifr_real_minutes")
        val ifrRealDecimal = c.getColumnIndexOrThrow("ifr_real_decimal")
        val ifrRealOriginFormat = c.getColumnIndexOrThrow("ifr_real_origin_format")
        val ifrHoodMinutes = c.getColumnIndexOrThrow("ifr_hood_minutes")
        val ifrHoodDecimal = c.getColumnIndexOrThrow("ifr_hood_decimal")
        val ifrHoodOriginFormat = c.getColumnIndexOrThrow("ifr_hood_origin_format")
        val totalMinutes = c.getColumnIndexOrThrow("total_minutes")
        val totalDecimal = c.getColumnIndexOrThrow("total_decimal")
        val totalOriginFormat = c.getColumnIndexOrThrow("total_origin_format")
        val navMinutes = c.getColumnIndexOrThrow("nav_minutes")
        val navDecimal = c.getColumnIndexOrThrow("nav_decimal")
        val navOriginFormat = c.getColumnIndexOrThrow("nav_origin_format")
        val simMinutes = c.getColumnIndexOrThrow("sim_minutes")
        val simDecimal = c.getColumnIndexOrThrow("sim_decimal")
        val simOriginFormat = c.getColumnIndexOrThrow("sim_origin_format")
        val roleName = c.getColumnIndexOrThrow("role_name")
        val pilotCanac = c.getColumnIndexOrThrow("pilot_canac")
        val isOtherCanacFlight = c.getColumnIndexOrThrow("is_other_canac_flight")
        val participatingPilot = c.getColumnIndexOrThrow("participating_pilot")
        val landings = c.getColumnIndexOrThrow("landings")
        val cycles = c.getColumnIndexOrThrow("cycles")
        val fuelTotal = c.getColumnIndexOrThrow("fuel_total")
        val pob = c.getColumnIndexOrThrow("pob")
        val cargo = c.getColumnIndexOrThrow("cargo")
        val navMiles = c.getColumnIndexOrThrow("nav_miles")
        val observations = c.getColumnIndexOrThrow("observations")
        val occurrencesNote = c.getColumnIndexOrThrow("occurrences_note")
        val initialRule = c.getColumnIndexOrThrow("initial_rule")
        val ruleTransitionsJson = c.getColumnIndexOrThrow("rule_transitions_json")
        val maintNextType = c.getColumnIndexOrThrow("maint_next_type")
        val maintNextAtHours = c.getColumnIndexOrThrow("maint_next_at_hours")
        val maintRemainingHours = c.getColumnIndexOrThrow("maint_remaining_hours")
        val photoUri = c.getColumnIndexOrThrow("photo_uri")
    }

    private fun fromCursor(c: Cursor, cols: FlightCursorColumns): FlightRecord {
        fun dur(minCol: Int, decCol: Int, fmtCol: Int): DurationValue {
            val mins = c.getIntOrNull(minCol)
            val dec = c.getDoubleOrNull(decCol)
            val fmtStr = c.getStringOrNull(fmtCol) ?: DurationOriginFormat.CALCULATED.name
            val fmt = runCatching { DurationOriginFormat.valueOf(fmtStr) }.getOrDefault(DurationOriginFormat.CALCULATED)
            return DurationValue(mins, dec, fmt)
        }

        val transitionsJson = c.getStringOrNull(cols.ruleTransitionsJson)
        val transitions: List<RuleTransition> = if (transitionsJson.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching<List<RuleTransition>> { gson.fromJson(transitionsJson, transitionsType) }.getOrDefault(emptyList())
        }

        return FlightRecord(
            id = c.getLong(cols.id),
            source = runCatching { FlightSource.valueOf(c.getString(cols.source)) }.getOrDefault(FlightSource.MANUAL),
            isCivRegistered = c.getInt(cols.isCivRegistered) == 1,
            createdAtMillis = c.getLong(cols.createdAtMillis),
            civRegisteredAt = c.getStringOrNull(cols.civRegisteredAt),
            date = c.getString(cols.flightDate),
            aircraftRegistration = c.getString(cols.aircraftReg),
            aircraftRegistrationNormalized = c.getString(cols.aircraftRegNorm),
            aircraftModel = c.getString(cols.aircraftModel),
            aircraftManufacturer = c.getStringOrNull(cols.aircraftManufacturer),
            aircraftSerialNumber = c.getStringOrNull(cols.aircraftSerial),
            aircraftCategory = c.getStringOrNull(cols.aircraftCategory),
            habilitacao = c.getStringOrNull(cols.habilitacao),
            logbookNumber = c.getStringOrNull(cols.logbookNumber),
            logbookPageNumber = c.getStringOrNull(cols.logbookPage),
            logbookLineNumber = c.getIntOrNull(cols.logbookLineNumber),
            natureza = c.getStringOrNull(cols.natureza),
            tpx = c.getStringOrNull(cols.tpx),
            experimental = c.getStringOrNull(cols.experimental),
            originIcao = c.getString(cols.originIcao),
            destinationIcao = c.getString(cols.destinationIcao),
            engineStartUtc = c.getStringOrNull(cols.engineStartUtc),
            takeoffUtc = c.getStringOrNull(cols.takeoffUtc),
            landingUtc = c.getStringOrNull(cols.landingUtc),
            engineCutoffUtc = c.getStringOrNull(cols.engineCutoffUtc),
            dayDuration = dur(cols.dayMinutes, cols.dayDecimal, cols.dayOriginFormat),
            nightDuration = dur(cols.nightMinutes, cols.nightDecimal, cols.nightOriginFormat),
            vfrDuration = dur(cols.vfrMinutes, cols.vfrDecimal, cols.vfrOriginFormat),
            ifrRealDuration = dur(cols.ifrRealMinutes, cols.ifrRealDecimal, cols.ifrRealOriginFormat),
            ifrHoodDuration = dur(cols.ifrHoodMinutes, cols.ifrHoodDecimal, cols.ifrHoodOriginFormat),
            totalDuration = dur(cols.totalMinutes, cols.totalDecimal, cols.totalOriginFormat),
            navigationDuration = dur(cols.navMinutes, cols.navDecimal, cols.navOriginFormat),
            simulatorDuration = dur(cols.simMinutes, cols.simDecimal, cols.simOriginFormat),
            roleName = c.getString(cols.roleName),
            pilotCanac = c.getStringOrNull(cols.pilotCanac),
            isOtherCanacFlight = c.getInt(cols.isOtherCanacFlight) == 1,
            participatingPilot = c.getStringOrNull(cols.participatingPilot),
            landings = c.getInt(cols.landings),
            cycles = c.getIntOrNull(cols.cycles),
            fuelTotal = c.getStringOrNull(cols.fuelTotal),
            pob = c.getIntOrNull(cols.pob),
            cargo = c.getStringOrNull(cols.cargo),
            navigationMiles = c.getDoubleOrNull(cols.navMiles),
            observations = c.getStringOrNull(cols.observations),
            occurrencesNote = c.getStringOrNull(cols.occurrencesNote),
            initialRule = runCatching { FlightRule.valueOf(c.getStringOrNull(cols.initialRule) ?: "VFR") }.getOrDefault(FlightRule.VFR),
            ruleTransitions = transitions,
            maintenanceNextType = c.getStringOrNull(cols.maintNextType),
            maintenanceNextAtHours = c.getDoubleOrNull(cols.maintNextAtHours),
            maintenanceRemainingHours = c.getDoubleOrNull(cols.maintRemainingHours),
            photoUri = c.getStringOrNull(cols.photoUri)
        )
    }

    private fun Cursor.getStringOrNull(index: Int): String? = if (isNull(index)) null else getString(index)
    private fun Cursor.getIntOrNull(index: Int): Int? = if (isNull(index)) null else getInt(index)
    private fun Cursor.getDoubleOrNull(index: Int): Double? = if (isNull(index)) null else getDouble(index)

    companion object {
        private const val KEY_CANAC = "canac"
        private const val KEY_CALC_BASE = "calculation_base"
        private const val KEY_THEME_MODE = "theme_mode"
        private const val KEY_GEMINI_KEY = "gemini_api_key"
        private const val KEY_GEMINI_MODEL = "gemini_model"
        private const val KEY_DECEA_KEY = "decea_api_key"
        private const val KEY_DECEA_PASS = "decea_api_pass"
        private const val KEY_GOOGLE_EMAIL = "google_account_email"
        private const val KEY_BACKUP_FREQ = "backup_frequency"
        private const val KEY_BACKUP_NETWORK = "backup_network_policy"
        private const val KEY_AUTO_LOCAL_ENABLED = "auto_backup_local_enabled"
        private const val KEY_AUTO_DRIVE_ENABLED = "auto_backup_drive_enabled"
        private const val KEY_LOCAL_BACKUP_URI = "local_backup_folder_uri"
        private const val KEY_LOCAL_BACKUP_NAME = "local_backup_folder_name"
        private const val KEY_LAST_LOCAL_AT = "last_local_backup_at"
        private const val KEY_LAST_LOCAL_HASH = "last_local_backup_hash"
        private const val KEY_LAST_LOCAL_STATUS = "last_local_backup_status"
        private const val KEY_LAST_DRIVE_AT = "last_drive_backup_at"
        private const val KEY_LAST_DRIVE_HASH = "last_drive_backup_hash"
        private const val KEY_LAST_DRIVE_STATUS = "last_drive_backup_status"
        private const val KEY_VOR_ALERT_DAYS = "vor_alert_days_before"
        private const val KEY_MAINT_ALERT_HOURS = "maint_alert_hours_threshold"
        private const val KEY_FUEL_AVG_DAYS = "fuel_avg_window_days"
        private const val KEY_MUTED_AIRCRAFT = "muted_aircraft_registrations"
        private const val KEY_LAST_AIRCRAFT_ALERT_DATE = "last_aircraft_alert_date_iso"
    }
}
