package com.flightlogger.app.domain.model

import com.flightlogger.app.domain.logic.RoleMapper

enum class FlightSource {
    CIV_IMPORT,
    LOGBOOK_PHOTO,
    MANUAL
}

enum class DurationOriginFormat {
    HHMM,
    DECIMAL,
    CALCULATED
}

enum class CalculationBase {
    ENGINE_START_TO_CUTOFF,
    TAKEOFF_TO_LANDING
}

enum class FlightRule {
    VFR,
    IFR
}

enum class PeriodFilterType {
    DAY,
    NIGHT
}

enum class IfrFilterType {
    IFR_REAL,
    IFR_HOOD
}

data class RuleTransition(
    val timeUtc: String,
    val toRule: FlightRule
)

data class DurationValue(
    val minutes: Int? = null,
    val originalDecimal: Double? = null,
    val originFormat: DurationOriginFormat = DurationOriginFormat.CALCULATED
) {
    val isEmpty: Boolean
        get() = minutes == null && originalDecimal == null

    val isPositive: Boolean
        get() = (minutes ?: 0) > 0 || (originalDecimal ?: 0.0) > 0.0

    fun hasLogbookDecimal(): Boolean =
        originFormat == DurationOriginFormat.DECIMAL && originalDecimal != null
}

data class FlightRecord(
    val id: Long = 0L,
    val source: FlightSource,
    val isCivRegistered: Boolean,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val civRegisteredAt: String? = null,

    val date: String, // yyyy-MM-dd
    val aircraftRegistration: String,
    val aircraftRegistrationNormalized: String,
    val aircraftModel: String,
    val aircraftManufacturer: String? = null,
    val aircraftSerialNumber: String? = null,
    val aircraftCategory: String? = null,
    val habilitacao: String? = null,
    val logbookNumber: String? = null,
    val logbookPageNumber: String? = null,
    val logbookLineNumber: Int? = null,
    val natureza: String? = null,
    val tpx: String? = null,
    val experimental: String? = null,

    val originIcao: String,
    val destinationIcao: String,
    val engineStartUtc: String? = null,
    val takeoffUtc: String? = null,
    val landingUtc: String? = null,
    val engineCutoffUtc: String? = null,

    val dayDuration: DurationValue = DurationValue(),
    val nightDuration: DurationValue = DurationValue(),
    val vfrDuration: DurationValue = DurationValue(),
    val ifrRealDuration: DurationValue = DurationValue(),
    val ifrHoodDuration: DurationValue = DurationValue(),
    val totalDuration: DurationValue = DurationValue(),
    val navigationDuration: DurationValue = DurationValue(),
    val simulatorDuration: DurationValue = DurationValue(),

    val roleName: String,
    val pilotCanac: String? = null,
    val isOtherCanacFlight: Boolean = false,
    val participatingPilot: String? = null,
    val landings: Int = 1,
    val cycles: Int? = null,
    val fuelTotal: String? = null,
    val pob: Int? = null,
    val cargo: String? = null,
    val navigationMiles: Double? = null,
    val observations: String? = null,
    val occurrencesNote: String? = null,

    val initialRule: FlightRule = FlightRule.VFR,
    val ruleTransitions: List<RuleTransition> = emptyList(),

    val maintenanceNextType: String? = null,
    val maintenanceNextAtHours: Double? = null,
    val maintenanceRemainingHours: Double? = null,
    val photoUri: String? = null
) {
    fun isSimulatorOnly(): Boolean =
        (simulatorDuration.minutes ?: 0) > 0 &&
            (dayDuration.minutes ?: 0) == 0 &&
            (nightDuration.minutes ?: 0) == 0

    fun isNonCountedGroundInstructor(): Boolean =
        RoleMapper.isGroundInstructorRole(roleName)

    fun isUserFlight(): Boolean = source == FlightSource.CIV_IMPORT || !isOtherCanacFlight

    fun hasLogbookClockTimes(): Boolean =
        !engineStartUtc.isNullOrBlank() && !engineCutoffUtc.isNullOrBlank()

    fun hasMissingLogbookData(): Boolean =
        !isSimulatorOnly() && !hasLogbookClockTimes()

    fun toLogbookEnrichmentPatch(): LogbookEnrichmentPatch = LogbookEnrichmentPatch(
        engineStartUtc = engineStartUtc,
        takeoffUtc = takeoffUtc,
        landingUtc = landingUtc,
        engineCutoffUtc = engineCutoffUtc,
        fuelTotal = fuelTotal,
        pob = pob,
        cargo = cargo,
        cycles = cycles,
        natureza = natureza,
        pilotCanac = pilotCanac,
        aircraftManufacturer = aircraftManufacturer,
        aircraftSerialNumber = aircraftSerialNumber,
        aircraftCategory = aircraftCategory,
        logbookNumber = logbookNumber,
        logbookPageNumber = logbookPageNumber,
        logbookLineNumber = logbookLineNumber,
        maintenanceNextType = maintenanceNextType,
        maintenanceNextAtHours = maintenanceNextAtHours,
        maintenanceRemainingHours = maintenanceRemainingHours,
        occurrencesNote = occurrencesNote,
        photoUri = photoUri
    )

    fun applyLogbookEnrichmentPatch(patch: LogbookEnrichmentPatch): FlightRecord = copy(
        engineStartUtc = patch.engineStartUtc,
        takeoffUtc = patch.takeoffUtc,
        landingUtc = patch.landingUtc,
        engineCutoffUtc = patch.engineCutoffUtc,
        fuelTotal = patch.fuelTotal,
        pob = patch.pob,
        cargo = patch.cargo,
        cycles = patch.cycles,
        natureza = patch.natureza,
        pilotCanac = patch.pilotCanac,
        aircraftManufacturer = patch.aircraftManufacturer,
        aircraftSerialNumber = patch.aircraftSerialNumber,
        aircraftCategory = patch.aircraftCategory,
        logbookNumber = patch.logbookNumber,
        logbookPageNumber = patch.logbookPageNumber,
        logbookLineNumber = patch.logbookLineNumber,
        maintenanceNextType = patch.maintenanceNextType,
        maintenanceNextAtHours = patch.maintenanceNextAtHours,
        maintenanceRemainingHours = patch.maintenanceRemainingHours,
        occurrencesNote = patch.occurrencesNote,
        photoUri = patch.photoUri
    )

    fun mergeWithIncomingLogbookPatch(incoming: LogbookEnrichmentPatch): LogbookEnrichmentPatch {
        fun pickStr(existing: String?, candidate: String?): String? =
            existing?.takeIf { it.isNotBlank() } ?: candidate?.takeIf { it.isNotBlank() }

        return LogbookEnrichmentPatch(
            engineStartUtc = pickStr(engineStartUtc, incoming.engineStartUtc),
            takeoffUtc = pickStr(takeoffUtc, incoming.takeoffUtc),
            landingUtc = pickStr(landingUtc, incoming.landingUtc),
            engineCutoffUtc = pickStr(engineCutoffUtc, incoming.engineCutoffUtc),
            fuelTotal = pickStr(fuelTotal, incoming.fuelTotal),
            pob = pob ?: incoming.pob,
            cargo = pickStr(cargo, incoming.cargo),
            cycles = cycles ?: incoming.cycles,
            natureza = pickStr(natureza, incoming.natureza),
            pilotCanac = pickStr(pilotCanac, incoming.pilotCanac),
            aircraftManufacturer = pickStr(aircraftManufacturer, incoming.aircraftManufacturer),
            aircraftSerialNumber = pickStr(aircraftSerialNumber, incoming.aircraftSerialNumber),
            aircraftCategory = pickStr(aircraftCategory, incoming.aircraftCategory),
            logbookNumber = pickStr(logbookNumber, incoming.logbookNumber),
            logbookPageNumber = pickStr(logbookPageNumber, incoming.logbookPageNumber),
            logbookLineNumber = logbookLineNumber ?: incoming.logbookLineNumber,
            maintenanceNextType = pickStr(maintenanceNextType, incoming.maintenanceNextType),
            maintenanceNextAtHours = maintenanceNextAtHours ?: incoming.maintenanceNextAtHours,
            maintenanceRemainingHours = maintenanceRemainingHours ?: incoming.maintenanceRemainingHours,
            occurrencesNote = pickStr(occurrencesNote, incoming.occurrencesNote),
            photoUri = pickStr(photoUri, incoming.photoUri)
        )
    }

    fun applyIncomingPhotoLogbookPatch(incoming: LogbookEnrichmentPatch): LogbookEnrichmentPatch {
        fun pickIncomingOrExisting(existing: String?, candidate: String?): String? =
            candidate?.takeIf { it.isNotBlank() } ?: existing?.takeIf { it.isNotBlank() }

        return LogbookEnrichmentPatch(
            engineStartUtc = pickIncomingOrExisting(engineStartUtc, incoming.engineStartUtc),
            takeoffUtc = pickIncomingOrExisting(takeoffUtc, incoming.takeoffUtc),
            landingUtc = pickIncomingOrExisting(landingUtc, incoming.landingUtc),
            engineCutoffUtc = pickIncomingOrExisting(engineCutoffUtc, incoming.engineCutoffUtc),
            fuelTotal = pickIncomingOrExisting(fuelTotal, incoming.fuelTotal),
            pob = incoming.pob ?: pob,
            cargo = pickIncomingOrExisting(cargo, incoming.cargo),
            cycles = incoming.cycles ?: cycles,
            natureza = pickIncomingOrExisting(natureza, incoming.natureza),
            pilotCanac = pickIncomingOrExisting(pilotCanac, incoming.pilotCanac),
            aircraftManufacturer = pickIncomingOrExisting(aircraftManufacturer, incoming.aircraftManufacturer),
            aircraftSerialNumber = pickIncomingOrExisting(aircraftSerialNumber, incoming.aircraftSerialNumber),
            aircraftCategory = pickIncomingOrExisting(aircraftCategory, incoming.aircraftCategory),
            logbookNumber = pickIncomingOrExisting(logbookNumber, incoming.logbookNumber),
            logbookPageNumber = pickIncomingOrExisting(logbookPageNumber, incoming.logbookPageNumber),
            logbookLineNumber = incoming.logbookLineNumber ?: logbookLineNumber,
            maintenanceNextType = pickIncomingOrExisting(maintenanceNextType, incoming.maintenanceNextType),
            maintenanceNextAtHours = incoming.maintenanceNextAtHours ?: maintenanceNextAtHours,
            maintenanceRemainingHours = incoming.maintenanceRemainingHours ?: maintenanceRemainingHours,
            occurrencesNote = pickIncomingOrExisting(occurrencesNote, incoming.occurrencesNote),
            photoUri = photoUri?.takeIf { it.isNotBlank() } ?: incoming.photoUri?.takeIf { it.isNotBlank() }
        )
    }

    fun effectiveTotalMinutes(): Int {
        if (isSimulatorOnly()) return 0
        val day = dayDuration.minutes ?: 0
        val night = nightDuration.minutes ?: 0
        if (source == FlightSource.CIV_IMPORT && (day + night) > 0) {
            return day + night
        }
        totalDuration.minutes?.let { return it }
        return day + night
    }
}

/**
 * Contains EXCLUSIVELY logbook-only fields that are missing in ANAC CIV exports.
 * Never holds any official CIV field (date, reg, model, origin, dest, role, landings, durations, NM, obs).
 */
data class LogbookEnrichmentPatch(
    val engineStartUtc: String? = null,
    val takeoffUtc: String? = null,
    val landingUtc: String? = null,
    val engineCutoffUtc: String? = null,
    val fuelTotal: String? = null,
    val pob: Int? = null,
    val cargo: String? = null,
    val cycles: Int? = null,
    val natureza: String? = null,
    val pilotCanac: String? = null,
    val aircraftManufacturer: String? = null,
    val aircraftSerialNumber: String? = null,
    val aircraftCategory: String? = null,
    val logbookNumber: String? = null,
    val logbookPageNumber: String? = null,
    val logbookLineNumber: Int? = null,
    val maintenanceNextType: String? = null,
    val maintenanceNextAtHours: Double? = null,
    val maintenanceRemainingHours: Double? = null,
    val occurrencesNote: String? = null,
    val photoUri: String? = null
)
