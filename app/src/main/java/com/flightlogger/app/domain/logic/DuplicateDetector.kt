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

    fun normalizeRegistration(registration: String?): String {
        return registration
            ?.uppercase(Locale.US)
            ?.replace(Regex("[^A-Z0-9]"), "")
            .orEmpty()
    }

    /**
     * Checks whether a candidate flight extracted from a logbook photo matches an existing flight in the DB.
     * - If existing flight has clock times (engineStart/takeoff), match by Date + NormalizedReg + Orig + Dest + clock time.
     * - If existing flight came from CIV (no clock times), match by Date + NormalizedReg + Orig + Dest + total duration within +/- 6 min.
     */
    fun isPhotoFlightDuplicate(candidate: FlightRecord, existingFlights: List<FlightRecord>): Boolean {
        val candReg = normalizeRegistration(candidate.aircraftRegistration)
        val candOrig = candidate.originIcao.trim().uppercase(Locale.US)
        val candDest = candidate.destinationIcao.trim().uppercase(Locale.US)
        val candStart = FlightTimeCalculator.normalizeClockHhmm(candidate.engineStartUtc)
        val candTakeoff = FlightTimeCalculator.normalizeClockHhmm(candidate.takeoffUtc)
        val candTotal = candidate.effectiveTotalMinutes()

        return existingFlights.any { existing ->
            if (existing.date != candidate.date) return@any false
            if (normalizeRegistration(existing.aircraftRegistration) != candReg) return@any false
            if (!existing.originIcao.trim().equals(candOrig, ignoreCase = true)) return@any false
            if (!existing.destinationIcao.trim().equals(candDest, ignoreCase = true)) return@any false

            val existStart = FlightTimeCalculator.normalizeClockHhmm(existing.engineStartUtc)
            val existTakeoff = FlightTimeCalculator.normalizeClockHhmm(existing.takeoffUtc)

            if (existStart != null || existTakeoff != null) {
                (candStart != null && candStart == existStart) ||
                    (candTakeoff != null && candTakeoff == existTakeoff)
            } else {
                val existTotal = existing.effectiveTotalMinutes()
                abs(candTotal - existTotal) <= 6
            }
        }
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
        val orderedExisting = existingFlights.sortedBy { it.id }

        return candidates.map { candidate ->
            val candReg = normalizeRegistration(candidate.aircraftRegistration)
            val candOrig = candidate.originIcao.trim().uppercase(Locale.US)
            val candDest = candidate.destinationIcao.trim().uppercase(Locale.US)
            val candStart = FlightTimeCalculator.normalizeClockHhmm(candidate.engineStartUtc)
            val candTakeoff = FlightTimeCalculator.normalizeClockHhmm(candidate.takeoffUtc)
            val candTotal = candidate.effectiveTotalMinutes()

            // 1. Exact clock-time match against any existing flight (already has logbook data)
            val clockDuplicate = orderedExisting.firstOrNull { existing ->
                if (existing.date != candidate.date) return@firstOrNull false
                if (normalizeRegistration(existing.aircraftRegistration) != candReg) return@firstOrNull false
                if (!existing.originIcao.trim().equals(candOrig, ignoreCase = true)) return@firstOrNull false
                if (!existing.destinationIcao.trim().equals(candDest, ignoreCase = true)) return@firstOrNull false

                val existStart = FlightTimeCalculator.normalizeClockHhmm(existing.engineStartUtc)
                val existTakeoff = FlightTimeCalculator.normalizeClockHhmm(existing.takeoffUtc)
                (existStart != null && candStart != null && candStart == existStart) ||
                    (existTakeoff != null && candTakeoff != null && candTakeoff == existTakeoff)
            }

            val sameDateRegCiv = orderedExisting.filter { existing ->
                existing.isCivRegistered &&
                    existing.date == candidate.date &&
                    normalizeRegistration(existing.aircraftRegistration) == candReg
            }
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

    /**
     * Filters new records from an XLT import against already-stored CIV records using a multiset signature
     * so legitimate identical legs flown twice on the same day are preserved while re-importing the same
     * XLT file does not create duplicates.
     */
    fun filterNewCivImports(
        imported: List<FlightRecord>,
        existing: List<FlightRecord>
    ): List<FlightRecord> {
        val existingCounts = mutableMapOf<String, Int>()
        existing.filter { it.isCivRegistered }.forEach { rec ->
            val sig = civSignature(rec)
            existingCounts[sig] = (existingCounts[sig] ?: 0) + 1
        }

        val toInsert = mutableListOf<FlightRecord>()
        for (rec in imported) {
            val sig = civSignature(rec)
            val remaining = existingCounts[sig] ?: 0
            if (remaining > 0) {
                existingCounts[sig] = remaining - 1
            } else {
                toInsert.add(rec)
            }
        }
        return toInsert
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
