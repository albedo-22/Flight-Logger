package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.FlightRecord
import java.util.Locale
import kotlin.math.abs

enum class PhotoMatchAction {
    INSERT_NEW,
    ENRICH_CIV,
    SKIP_DUPLICATE
}

data class PhotoFlightMatch(
    val action: PhotoMatchAction,
    val matchedFlight: FlightRecord? = null,
    val alternativeCivCandidates: List<FlightRecord> = emptyList()
)

object DuplicateDetector {

    private val NON_ALPHANUM_REGEX = Regex("[^A-Z0-9]")

    fun normalizeRegistration(registration: String?): String {
        return registration
            ?.uppercase(Locale.US)
            ?.replace(NON_ALPHANUM_REGEX, "")
            .orEmpty()
    }

    /**
     * Matches each extracted logbook line 1-to-1 against existing flights:
     * - ENRICH_CIV when a CIV flight matches and still lacks logbook clock times
     * - SKIP_DUPLICATE when a matching flight already has clock times
     * - INSERT_NEW otherwise
     */
    fun matchPhotoFlights(
        candidates: List<FlightRecord>,
        existingFlights: List<FlightRecord>
    ): List<PhotoFlightMatch> {
        val usedCivIds = mutableSetOf<Long>()
        val existingByDateAndReg = existingFlights
            .sortedBy { it.id }
            .groupBy { it.date to normalizeRegistration(it.aircraftRegistration) }

        return candidates.map { candidate ->
            val candReg = normalizeRegistration(candidate.aircraftRegistration)
            val candOrig = candidate.originIcao.trim().uppercase(Locale.US)
            val candDest = candidate.destinationIcao.trim().uppercase(Locale.US)
            val candStart = FlightTimeCalculator.normalizeClockHhmm(candidate.engineStartUtc)
            val candTakeoff = FlightTimeCalculator.normalizeClockHhmm(candidate.takeoffUtc)
            val candTotal = candidate.effectiveTotalMinutes()

            val sameDateRegFlights = existingByDateAndReg[candidate.date to candReg].orEmpty()

            // 1. Exact clock-time match against any existing flight (already has logbook data)
            val clockDuplicate = sameDateRegFlights.firstOrNull { existing ->
                if (!existing.originIcao.trim().equals(candOrig, ignoreCase = true)) return@firstOrNull false
                if (!existing.destinationIcao.trim().equals(candDest, ignoreCase = true)) return@firstOrNull false

                val existStart = FlightTimeCalculator.normalizeClockHhmm(existing.engineStartUtc)
                val existTakeoff = FlightTimeCalculator.normalizeClockHhmm(existing.takeoffUtc)
                (existStart != null && candStart != null && candStart == existStart) ||
                    (existTakeoff != null && candTakeoff != null && candTakeoff == existTakeoff)
            }

            val sameDateRegCiv = sameDateRegFlights.filter { it.isCivRegistered }
            val sameLegCiv = sameDateRegCiv.filter { existing ->
                existing.originIcao.trim().equals(candOrig, ignoreCase = true) &&
                    existing.destinationIcao.trim().equals(candDest, ignoreCase = true)
            }

            if (clockDuplicate != null) {
                return@map PhotoFlightMatch(
                    action = PhotoMatchAction.SKIP_DUPLICATE,
                    matchedFlight = clockDuplicate,
                    alternativeCivCandidates = sameLegCiv.ifEmpty { sameDateRegCiv }
                )
            }

            if (candidate.isOtherCanacFlight) {
                return@map PhotoFlightMatch(
                    action = PhotoMatchAction.INSERT_NEW,
                    matchedFlight = null,
                    alternativeCivCandidates = emptyList()
                )
            }

            // 2. Match against CIV flights without clock times (1-to-1 via usedCivIds)
            val durationMatchedCiv = sameLegCiv.filter { existing ->
                candTotal == 0 || abs(candTotal - existing.effectiveTotalMinutes()) <= 6
            }

            val enrichTarget = durationMatchedCiv.firstOrNull {
                it.hasMissingLogbookData() && !usedCivIds.contains(it.id)
            }
            if (enrichTarget != null) {
                usedCivIds.add(enrichTarget.id)
                return@map PhotoFlightMatch(
                    action = PhotoMatchAction.ENRICH_CIV,
                    matchedFlight = enrichTarget,
                    alternativeCivCandidates = sameLegCiv.ifEmpty { sameDateRegCiv }
                )
            }

            val alreadyEnrichedCiv = durationMatchedCiv.firstOrNull { !it.hasMissingLogbookData() }
            if (alreadyEnrichedCiv != null) {
                return@map PhotoFlightMatch(
                    action = PhotoMatchAction.SKIP_DUPLICATE,
                    matchedFlight = alreadyEnrichedCiv,
                    alternativeCivCandidates = sameLegCiv.ifEmpty { sameDateRegCiv }
                )
            }

            // 3. No matching CIV flight -> new flight
            PhotoFlightMatch(
                action = PhotoMatchAction.INSERT_NEW,
                matchedFlight = null,
                alternativeCivCandidates = sameLegCiv.ifEmpty { sameDateRegCiv }
            )
        }
    }

    fun civSignature(rec: FlightRecord): String {
        return listOf(
            rec.date,
            normalizeRegistration(rec.aircraftRegistration),
            rec.originIcao.trim().uppercase(Locale.US),
            rec.destinationIcao.trim().uppercase(Locale.US),
            rec.roleName.trim(),
            rec.dayDuration.minutes ?: 0,
            rec.nightDuration.minutes ?: 0,
            rec.navigationDuration.minutes ?: 0,
            rec.ifrRealDuration.minutes ?: 0,
            rec.ifrHoodDuration.minutes ?: 0,
            rec.simulatorDuration.minutes ?: 0,
            rec.landings,
            rec.observations.orEmpty().trim(),
            rec.civRegisteredAt.orEmpty().trim()
        ).joinToString("|")
    }

    fun civSignatureWithoutTimestamp(rec: FlightRecord): String {
        return listOf(
            rec.date,
            normalizeRegistration(rec.aircraftRegistration),
            rec.originIcao.trim().uppercase(Locale.US),
            rec.destinationIcao.trim().uppercase(Locale.US),
            rec.roleName.trim(),
            rec.dayDuration.minutes ?: 0,
            rec.nightDuration.minutes ?: 0,
            rec.navigationDuration.minutes ?: 0,
            rec.ifrRealDuration.minutes ?: 0,
            rec.ifrHoodDuration.minutes ?: 0,
            rec.simulatorDuration.minutes ?: 0,
            rec.landings
        ).joinToString("|")
    }
}
