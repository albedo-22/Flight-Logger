package com.flightlogger.app.data.local

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import com.flightlogger.app.BuildConfig
import com.flightlogger.app.data.backup.BackupIntegrity
import com.flightlogger.app.domain.logic.DuplicateDetector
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
import java.time.format.DateTimeFormatter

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
            putSetting(db, KEY_GEMINI_MODEL, newSettings.geminiModel.trim().ifEmpty { "gemini-4-hydrogen" })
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
        _settings.value = readSettingsInternal()
    }

    suspend fun toggleMuteAircraft(regNormalized: String) = withContext(Dispatchers.IO) {
        val current = _settings.value
        val nextSet = current.mutedAircraftRegistrations.toMutableSet().apply {
            if (!add(regNormalized)) remove(regNormalized)
        }
        val db = dbHelper.writableDatabase
        putSetting(db, KEY_MUTED_AIRCRAFT, nextSet.sorted().joinToString(","))
        _settings.value = readSettingsInternal()
    }

    suspend fun updateLastAircraftAlertDate(dateIso: String) = withContext(Dispatchers.IO) {
        val db = dbHelper.writableDatabase
        putSetting(db, KEY_LAST_AIRCRAFT_ALERT_DATE, dateIso)
        _settings.value = readSettingsInternal()
    }

    suspend fun upsertVorCheck(record: VorCheckRecord) = withContext(Dispatchers.IO) {
        val regNorm = DuplicateDetector.normalizeRegistration(record.aircraftRegistration)
        val clean = record.copy(
            aircraftRegistration = record.aircraftRegistration.trim().uppercase(),
            aircraftRegistrationNormalized = regNorm
        )
        val db = dbHelper.writableDatabase
        val cv = ContentValues().apply {
            put("aircraft_reg", clean.aircraftRegistration)
            put("aircraft_reg_norm", clean.aircraftRegistrationNormalized)
            put("check_date", clean.checkDate)
            put("expiration_date", clean.expirationDate)
            put("is_approved_ifr", if (clean.isApprovedForIfr) 1 else 0)
            put("details", clean.details?.takeIf { it.isNotBlank() })
            put("created_at_millis", clean.createdAtMillis)
        }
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
        _settings.value = readSettingsInternal()
    }

    private fun putSetting(db: SQLiteDatabase, key: String, value: String) {
        val cv = ContentValues().apply {
            put("setting_key", key)
            put("setting_value", value)
        }
        db.insertWithOnConflict(FlightDatabaseHelper.TABLE_SETTINGS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    suspend fun insertNewFlights(records: List<FlightRecord>, requireCanac: Boolean = true): Int =
        withContext(Dispatchers.IO) {
            if (requireCanac && _settings.value.canac.isBlank()) {
                throw IllegalStateException("Configure seu CANAC antes de inserir voos.")
            }
            if (records.isEmpty()) return@withContext 0

            val db = dbHelper.writableDatabase
            var inserted = 0
            db.beginTransaction()
            try {
                for (record in records) {
                    val normalized = record.copy(
                        aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(record.aircraftRegistration)
                    )
                    val id = db.insert(FlightDatabaseHelper.TABLE_FLIGHTS, null, toContentValues(normalized))
                    if (id > 0) inserted++
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            _flights.value = readAllFlightsInternal()
            inserted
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

    suspend fun importCivFlights(parsedRecords: List<FlightRecord>): Pair<Int, Int> =
        withContext(Dispatchers.IO) {
            if (_settings.value.canac.isBlank()) {
                throw IllegalStateException("Configure seu CANAC antes de importar voos da CIV.")
            }
            val existing = readAllFlightsInternal()
            val newOnes = DuplicateDetector.filterNewCivImports(parsedRecords, existing)
            val inserted = if (newOnes.isNotEmpty()) {
                insertNewFlights(newOnes, requireCanac = false)
            } else {
                0
            }
            val skippedDuplicates = parsedRecords.size - newOnes.size
            inserted to skippedDuplicates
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
        val nowStr = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
        val cv = ContentValues().apply {
            put("is_civ_registered", 1)
            put("civ_registered_at", nowStr)
        }
        db.update(FlightDatabaseHelper.TABLE_FLIGHTS, cv, "id = ?", arrayOf(id.toString()))
        _flights.value = readAllFlightsInternal()
    }

    /**
     * Updates EXCLUSIVELY logbook-only fields for a CIV-registered flight.
     * Official CIV columns are NEVER included in ContentValues, guaranteeing immutability.
     */
    suspend fun enrichCivFlightLogbookFields(flightId: Long, patch: LogbookEnrichmentPatch) =
        withContext(Dispatchers.IO) {
            val db = dbHelper.writableDatabase
            getFlightByIdInternal(db, flightId)
                ?: throw IllegalArgumentException("Voo não encontrado.")
            db.update(
                FlightDatabaseHelper.TABLE_FLIGHTS,
                toEnrichmentContentValues(patch),
                "id = ?",
                arrayOf(flightId.toString())
            )
            _flights.value = readAllFlightsInternal()
        }

    suspend fun applyReviewActions(
        toInsert: List<FlightRecord>,
        toEnrich: List<Pair<Long, LogbookEnrichmentPatch>>
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (toInsert.isNotEmpty() && _settings.value.canac.isBlank()) {
            throw IllegalStateException("Configure seu CANAC antes de inserir voos.")
        }
        val db = dbHelper.writableDatabase
        var insertedCount = 0
        var enrichedCount = 0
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
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
        _flights.value = readAllFlightsInternal()
        insertedCount to enrichedCount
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
                arrayOf(icao.uppercase(), dateIso)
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
            put("icao", entry.icao.uppercase())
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
                    val cv = ContentValues().apply {
                        put("aircraft_reg", check.aircraftRegistration)
                        put("aircraft_reg_norm", DuplicateDetector.normalizeRegistration(check.aircraftRegistration))
                        put("check_date", check.checkDate)
                        put("expiration_date", check.expirationDate)
                        put("is_approved_ifr", if (check.isApprovedForIfr) 1 else 0)
                        put("details", check.details)
                        put("created_at_millis", check.createdAtMillis)
                    }
                    db.insert(FlightDatabaseHelper.TABLE_VOR_CHECKS, null, cv)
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

    private fun readAllFlightsInternal(): List<FlightRecord> {
        val db = dbHelper.readableDatabase
        val list = mutableListOf<FlightRecord>()
        db.rawQuery(
            "SELECT * FROM ${FlightDatabaseHelper.TABLE_FLIGHTS} ORDER BY flight_date DESC, COALESCE(engine_start_utc, '00:00') DESC, id DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                list.add(fromCursor(c))
            }
        }
        return list
    }

    private fun getFlightByIdInternal(db: SQLiteDatabase, id: Long): FlightRecord? {
        db.rawQuery(
            "SELECT * FROM ${FlightDatabaseHelper.TABLE_FLIGHTS} WHERE id = ?",
            arrayOf(id.toString())
        ).use { c ->
            return if (c.moveToFirst()) fromCursor(c) else null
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

    private fun fromCursor(c: Cursor): FlightRecord {
        fun col(name: String) = c.getColumnIndexOrThrow(name)
        fun str(name: String): String? = c.getStringOrNull(col(name))
        fun intOrNull(name: String): Int? = c.getIntOrNull(col(name))
        fun dblOrNull(name: String): Double? = c.getDoubleOrNull(col(name))
        fun dur(prefix: String): DurationValue {
            val mins = intOrNull("${prefix}_minutes")
            val dec = dblOrNull("${prefix}_decimal")
            val fmtStr = str("${prefix}_origin_format") ?: DurationOriginFormat.CALCULATED.name
            val fmt = runCatching { DurationOriginFormat.valueOf(fmtStr) }.getOrDefault(DurationOriginFormat.CALCULATED)
            return DurationValue(mins, dec, fmt)
        }

        val transitionsJson = str("rule_transitions_json")
        val transitions: List<RuleTransition> = if (transitionsJson.isNullOrBlank()) {
            emptyList()
        } else {
            runCatching<List<RuleTransition>> { gson.fromJson(transitionsJson, transitionsType) }.getOrDefault(emptyList())
        }

        return FlightRecord(
            id = c.getLong(col("id")),
            source = runCatching { FlightSource.valueOf(c.getString(col("source"))) }.getOrDefault(FlightSource.MANUAL),
            isCivRegistered = c.getInt(col("is_civ_registered")) == 1,
            createdAtMillis = c.getLong(col("created_at_millis")),
            civRegisteredAt = str("civ_registered_at"),
            date = c.getString(col("flight_date")),
            aircraftRegistration = c.getString(col("aircraft_reg")),
            aircraftRegistrationNormalized = c.getString(col("aircraft_reg_norm")),
            aircraftModel = c.getString(col("aircraft_model")),
            aircraftManufacturer = str("aircraft_manufacturer"),
            aircraftSerialNumber = str("aircraft_serial"),
            aircraftCategory = str("aircraft_category"),
            habilitacao = str("habilitacao"),
            logbookNumber = str("logbook_number"),
            logbookPageNumber = str("logbook_page"),
            logbookLineNumber = intOrNull("logbook_line_number"),
            natureza = str("natureza"),
            tpx = str("tpx"),
            experimental = str("experimental"),
            originIcao = c.getString(col("origin_icao")),
            destinationIcao = c.getString(col("destination_icao")),
            engineStartUtc = str("engine_start_utc"),
            takeoffUtc = str("takeoff_utc"),
            landingUtc = str("landing_utc"),
            engineCutoffUtc = str("engine_cutoff_utc"),
            dayDuration = dur("day"),
            nightDuration = dur("night"),
            vfrDuration = dur("vfr"),
            ifrRealDuration = dur("ifr_real"),
            ifrHoodDuration = dur("ifr_hood"),
            totalDuration = dur("total"),
            navigationDuration = dur("nav"),
            simulatorDuration = dur("sim"),
            roleName = c.getString(col("role_name")),
            pilotCanac = str("pilot_canac"),
            isOtherCanacFlight = c.getInt(col("is_other_canac_flight")) == 1,
            participatingPilot = str("participating_pilot"),
            landings = c.getInt(col("landings")),
            cycles = intOrNull("cycles"),
            fuelTotal = str("fuel_total"),
            pob = intOrNull("pob"),
            cargo = str("cargo"),
            navigationMiles = dblOrNull("nav_miles"),
            observations = str("observations"),
            occurrencesNote = str("occurrences_note"),
            initialRule = runCatching { FlightRule.valueOf(str("initial_rule") ?: "VFR") }.getOrDefault(FlightRule.VFR),
            ruleTransitions = transitions,
            maintenanceNextType = str("maint_next_type"),
            maintenanceNextAtHours = dblOrNull("maint_next_at_hours"),
            maintenanceRemainingHours = dblOrNull("maint_remaining_hours"),
            photoUri = str("photo_uri")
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
