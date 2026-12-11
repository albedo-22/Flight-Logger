package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import java.util.Locale
import kotlin.math.abs
import kotlin.math.min

enum class PhotoMatchAction {
    INSERT_NEW,
    ENRICH_CIV,
    UPDATE_EXISTING,
    SKIP_DUPLICATE
}

enum class PhotoFieldDiffKind {
    COMPLEMENTARY,
    DIFFERENT
}

data class PhotoFieldDiff(
    val fieldLabel: String,
    val reviewField: ReviewField?,
    val kind: PhotoFieldDiffKind,
    val existingValue: String? = null,
    val incomingValue: String
)

data class PhotoFlightMatch(
    val action: PhotoMatchAction,
    val matchedFlight: FlightRecord? = null,
    val alternativeCivCandidates: List<FlightRecord> = emptyList(),
    val fieldDiffs: List<PhotoFieldDiff> = emptyList()
)

object DuplicateDetector {

    private const val MINUTES_PER_DAY = 1440
    private val NON_ALPHANUM_REGEX = Regex("[^A-Z0-9]")
    private val WHITESPACE_REGEX = Regex("\\s+")

    fun normalizeRegistration(registration: String?): String {
        return registration
            ?.uppercase(Locale.US)
            ?.replace(NON_ALPHANUM_REGEX, "")
            .orEmpty()
    }

    private fun normalizeTextCollapsed(raw: String?): String? {
        val trimmed = raw?.trim()?.replace(WHITESPACE_REGEX, " ")?.takeIf { it.isNotEmpty() } ?: return null
        return trimmed.uppercase(Locale.US)
    }

    private fun normalizeNoSpaces(raw: String?): String? {
        val trimmed = raw?.trim()?.replace(WHITESPACE_REGEX, "")?.takeIf { it.isNotEmpty() } ?: return null
        return trimmed.uppercase(Locale.US)
    }

    private fun normalizePageNumber(raw: String?): String? {
        val upper = raw?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() } ?: return null
        return if (upper.all { it.isDigit() }) {
            upper.trimStart('0').ifEmpty { "0" }
        } else {
            upper
        }
    }

    private fun clockDistanceMinutes(aHhmm: String?, bHhmm: String?): Int? {
        val a = FlightTimeCalculator.parseHhmmToMinutes(FlightTimeCalculator.normalizeClockHhmm(aHhmm)) ?: return null
        val b = FlightTimeCalculator.parseHhmmToMinutes(FlightTimeCalculator.normalizeClockHhmm(bHhmm)) ?: return null
        val diff = abs(a - b)
        return min(diff, MINUTES_PER_DAY - diff)
    }

    /**
     * Matches each extracted logbook line 1-to-1 against existing flights:
     * - SKIP_DUPLICATE when a matching flight exists and no complementary or different fields are detected
     * - ENRICH_CIV when a matching CIV flight has missing/complementary or different logbook fields
     * - UPDATE_EXISTING when a matching non-CIV flight has complementary or different fields
     * - INSERT_NEW otherwise
     */
    fun matchPhotoFlights(
        candidates: List<FlightRecord>,
        existingFlights: List<FlightRecord>,
        writtenTotalsList: List<ExtractedWrittenTotals?>? = null,
        explicitLandingsList: List<Boolean>? = null
    ): List<PhotoFlightMatch> {
        val usedExistingIds = mutableSetOf<Long>()
        val existingByDateAndReg = existingFlights
            .sortedBy { it.id }
            .groupBy { it.date to normalizeRegistration(it.aircraftRegistration) }

        return candidates.mapIndexed { idx, candidate ->
            val candReg = normalizeRegistration(candidate.aircraftRegistration)
            val candOrig = candidate.originIcao.trim().uppercase(Locale.US)
            val candDest = candidate.destinationIcao.trim().uppercase(Locale.US)
            val candStart = FlightTimeCalculator.normalizeClockHhmm(candidate.engineStartUtc)
            val candTakeoff = FlightTimeCalculator.normalizeClockHhmm(candidate.takeoffUtc)
            val candLanding = FlightTimeCalculator.normalizeClockHhmm(candidate.landingUtc)
            val candCutoff = FlightTimeCalculator.normalizeClockHhmm(candidate.engineCutoffUtc)
            val candTotal = candidate.effectiveTotalMinutes()
            val writtenTotals = writtenTotalsList?.getOrNull(idx)
            val hasExplicitLandings = explicitLandingsList?.getOrNull(idx) ?: true

            val sameDateRegFlights = existingByDateAndReg[candidate.date to candReg].orEmpty()
            val sameDateRegCiv = sameDateRegFlights.filter { it.isCivRegistered }
            val sameLegCiv = sameDateRegCiv.filter { existing ->
                existing.originIcao.trim().equals(candOrig, ignoreCase = true) &&
                    existing.destinationIcao.trim().equals(candDest, ignoreCase = true)
            }
            val alternatives = if (candidate.isOtherCanacFlight) emptyList() else sameLegCiv.ifEmpty { sameDateRegCiv }

            val sameLegUnused = sameDateRegFlights.filter { existing ->
                !usedExistingIds.contains(existing.id) &&
                    existing.originIcao.trim().equals(candOrig, ignoreCase = true) &&
                    existing.destinationIcao.trim().equals(candDest, ignoreCase = true)
            }

            // Step A: Exact clock-time match on unused same-date/reg/leg flights
            val startOrTakeoffMatch = sameLegUnused.firstOrNull { existing ->
                val existStart = FlightTimeCalculator.normalizeClockHhmm(existing.engineStartUtc)
                val existTakeoff = FlightTimeCalculator.normalizeClockHhmm(existing.takeoffUtc)
                (existStart != null && candStart != null && candStart == existStart) ||
                    (existTakeoff != null && candTakeoff != null && candTakeoff == existTakeoff)
            }
            val clockMatch = startOrTakeoffMatch ?: sameLegUnused.firstOrNull { existing ->
                val existLanding = FlightTimeCalculator.normalizeClockHhmm(existing.landingUtc)
                val existCutoff = FlightTimeCalculator.normalizeClockHhmm(existing.engineCutoffUtc)
                (existLanding != null && candLanding != null && candLanding == existLanding) ||
                    (existCutoff != null && candCutoff != null && candCutoff == existCutoff)
            }

            // Step B: Fallback match against CIV or incomplete non-CIV user flights
            val matchedFlight: FlightRecord? = clockMatch ?: if (!candidate.isOtherCanacFlight) {
                val candHasAnyClock = candStart != null || candTakeoff != null || candLanding != null || candCutoff != null
                val candPage = normalizePageNumber(candidate.logbookPageNumber)

                val durationMatchedCiv = sameLegCiv.filter { existing ->
                    !usedExistingIds.contains(existing.id) &&
                        (candTotal == 0 || abs(candTotal - existing.effectiveTotalMinutes()) <= 6)
                }

                val missingCivTarget = durationMatchedCiv.firstOrNull { it.hasMissingLogbookData() }
                val enrichedCivTarget = if (missingCivTarget == null) {
                    durationMatchedCiv.firstOrNull { existing ->
                        if (!candHasAnyClock) {
                            true
                        } else {
                            val startClose = clockDistanceMinutes(candStart, existing.engineStartUtc)?.let { it <= 15 } == true
                            val cutoffClose = clockDistanceMinutes(candCutoff, existing.engineCutoffUtc)?.let { it <= 15 } == true
                            val existPage = normalizePageNumber(existing.logbookPageNumber)
                            val samePageLine = candPage != null && existPage != null && candPage == existPage &&
                                candidate.logbookLineNumber != null &&
                                candidate.logbookLineNumber == existing.logbookLineNumber
                            startClose || cutoffClose || samePageLine
                        }
                    }
                } else null

                missingCivTarget ?: enrichedCivTarget ?: sameLegUnused.firstOrNull { existing ->
                    !existing.isCivRegistered &&
                        !existing.isOtherCanacFlight &&
                        existing.hasMissingLogbookData() &&
                        (candTotal == 0 || abs(candTotal - existing.effectiveTotalMinutes()) <= 6)
                }
            } else {
                null
            }

            // Step C & D: Classify matched flight by diffs, or insert as new
            if (matchedFlight != null) {
                usedExistingIds.add(matchedFlight.id)
                val diffs = detectFieldDiffs(
                    existing = matchedFlight,
                    incoming = candidate,
                    writtenTotals = writtenTotals,
                    hasExplicitLandings = hasExplicitLandings
                )
                when {
                    diffs.isEmpty() -> PhotoFlightMatch(
                        action = PhotoMatchAction.SKIP_DUPLICATE,
                        matchedFlight = matchedFlight,
                        alternativeCivCandidates = alternatives,
                        fieldDiffs = emptyList()
                    )
                    matchedFlight.isCivRegistered -> PhotoFlightMatch(
                        action = PhotoMatchAction.ENRICH_CIV,
                        matchedFlight = matchedFlight,
                        alternativeCivCandidates = alternatives,
                        fieldDiffs = diffs
                    )
                    else -> PhotoFlightMatch(
                        action = PhotoMatchAction.UPDATE_EXISTING,
                        matchedFlight = matchedFlight,
                        alternativeCivCandidates = alternatives,
                        fieldDiffs = diffs
                    )
                }
            } else {
                PhotoFlightMatch(
                    action = PhotoMatchAction.INSERT_NEW,
                    matchedFlight = null,
                    alternativeCivCandidates = alternatives,
                    fieldDiffs = emptyList()
                )
            }
        }
    }

    fun detectFieldDiffs(
        existing: FlightRecord,
        incoming: FlightRecord,
        writtenTotals: ExtractedWrittenTotals? = null,
        hasExplicitLandings: Boolean = true
    ): List<PhotoFieldDiff> {
        val diffs = mutableListOf<PhotoFieldDiff>()

        fun checkClock(label: String, field: ReviewField, existRaw: String?, incRaw: String?) {
            val incNorm = FlightTimeCalculator.normalizeClockHhmm(incRaw) ?: return
            val existNorm = FlightTimeCalculator.normalizeClockHhmm(existRaw)
            if (existNorm == null) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = label,
                        reviewField = field,
                        kind = PhotoFieldDiffKind.COMPLEMENTARY,
                        existingValue = null,
                        incomingValue = incNorm
                    )
                )
            } else if (existNorm != incNorm) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = label,
                        reviewField = field,
                        kind = PhotoFieldDiffKind.DIFFERENT,
                        existingValue = existNorm,
                        incomingValue = incNorm
                    )
                )
            }
        }

        fun checkText(
            label: String,
            field: ReviewField?,
            existRaw: String?,
            incRaw: String?,
            normalizer: (String?) -> String? = ::normalizeTextCollapsed
        ) {
            val incTrimmed = incRaw?.trim()?.takeIf { it.isNotEmpty() } ?: return
            val incNorm = normalizer(incTrimmed) ?: return
            val existTrimmed = existRaw?.trim()?.takeIf { it.isNotEmpty() }
            val existNorm = normalizer(existTrimmed)
            if (existNorm == null) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = label,
                        reviewField = field,
                        kind = PhotoFieldDiffKind.COMPLEMENTARY,
                        existingValue = null,
                        incomingValue = incTrimmed
                    )
                )
            } else if (existNorm != incNorm) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = label,
                        reviewField = field,
                        kind = PhotoFieldDiffKind.DIFFERENT,
                        existingValue = existTrimmed,
                        incomingValue = incTrimmed
                    )
                )
            }
        }

        fun checkInt(label: String, field: ReviewField, existVal: Int?, incVal: Int?) {
            val inc = incVal ?: return
            if (existVal == null) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = label,
                        reviewField = field,
                        kind = PhotoFieldDiffKind.COMPLEMENTARY,
                        existingValue = null,
                        incomingValue = inc.toString()
                    )
                )
            } else if (existVal != inc) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = label,
                        reviewField = field,
                        kind = PhotoFieldDiffKind.DIFFERENT,
                        existingValue = existVal.toString(),
                        incomingValue = inc.toString()
                    )
                )
            }
        }

        fun checkDouble1(label: String, field: ReviewField, existVal: Double?, incVal: Double?) {
            val inc = incVal ?: return
            val incStr = String.format(Locale.US, "%.1f", inc)
            if (existVal == null) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = label,
                        reviewField = field,
                        kind = PhotoFieldDiffKind.COMPLEMENTARY,
                        existingValue = null,
                        incomingValue = incStr
                    )
                )
            } else if (abs(existVal - inc) >= 0.05) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = label,
                        reviewField = field,
                        kind = PhotoFieldDiffKind.DIFFERENT,
                        existingValue = String.format(Locale.US, "%.1f", existVal),
                        incomingValue = incStr
                    )
                )
            }
        }

        // 16 visible logbook fields compared for both CIV and non-CIV records
        checkClock("Acionamento", ReviewField.ENGINE_START_UTC, existing.engineStartUtc, incoming.engineStartUtc)
        checkClock("Decolagem", ReviewField.TAKEOFF_UTC, existing.takeoffUtc, incoming.takeoffUtc)
        checkClock("Pouso", ReviewField.LANDING_UTC, existing.landingUtc, incoming.landingUtc)
        checkClock("Corte", ReviewField.ENGINE_CUTOFF_UTC, existing.engineCutoffUtc, incoming.engineCutoffUtc)

        checkText("Combustível", ReviewField.FUEL_TOTAL, existing.fuelTotal, incoming.fuelTotal, ::normalizeNoSpaces)
        checkText("Carga", ReviewField.CARGO, existing.cargo, incoming.cargo)
        checkInt("POB", ReviewField.POB, existing.pob, incoming.pob)
        checkInt("Ciclos", ReviewField.CYCLES, existing.cycles, incoming.cycles)
        checkText("Natureza", ReviewField.NATUREZA, existing.natureza, incoming.natureza)
        checkText("Diário Nº", ReviewField.LOGBOOK_NUMBER, existing.logbookNumber, incoming.logbookNumber)
        checkText("Página", ReviewField.LOGBOOK_PAGE, existing.logbookPageNumber, incoming.logbookPageNumber, ::normalizePageNumber)
        checkInt("Linha", ReviewField.LOGBOOK_LINE, existing.logbookLineNumber, incoming.logbookLineNumber)
        checkText("Próx. Manut.", ReviewField.MAINTENANCE_NEXT_TYPE, existing.maintenanceNextType, incoming.maintenanceNextType)
        checkDouble1("Célula Próx. (H)", ReviewField.MAINTENANCE_NEXT_AT, existing.maintenanceNextAtHours, incoming.maintenanceNextAtHours)
        checkDouble1("Manut. Disponível (H)", ReviewField.MAINTENANCE_REMAINING, existing.maintenanceRemainingHours, incoming.maintenanceRemainingHours)
        checkText("Ocorrência(s)", null, existing.occurrencesNote, incoming.occurrencesNote)

        // Additional editable fields for non-CIV existing records
        if (!existing.isCivRegistered) {
            checkText("Modelo", ReviewField.AIRCRAFT_MODEL, existing.aircraftModel, incoming.aircraftModel)
            checkText("Função", null, existing.roleName, incoming.roleName)

            if (existing.isOtherCanacFlight != incoming.isOtherCanacFlight) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = "CANAC",
                        reviewField = null,
                        kind = PhotoFieldDiffKind.DIFFERENT,
                        existingValue = if (existing.isOtherCanacFlight) "Outro CANAC" else "Meu CANAC",
                        incomingValue = if (incoming.isOtherCanacFlight) "Outro CANAC" else "Meu CANAC"
                    )
                )
            }

            if (hasExplicitLandings && incoming.landings != existing.landings) {
                diffs.add(
                    PhotoFieldDiff(
                        fieldLabel = "Pousos",
                        reviewField = ReviewField.LANDINGS,
                        kind = PhotoFieldDiffKind.DIFFERENT,
                        existingValue = existing.landings.toString(),
                        incomingValue = incoming.landings.toString()
                    )
                )
            }

            checkText("Observação", null, existing.observations, incoming.observations)

            if (writtenTotals != null) {
                fun checkDuration(
                    label: String,
                    field: ReviewField,
                    existingDur: DurationValue,
                    written: DurationValue?
                ) {
                    if (written == null || written.isEmpty) return
                    val incDisplay = FlightTimeCalculator.formatDurationDisplay(
                        written,
                        showDecimal = written.hasLogbookDecimal()
                    )
                    val existDisplay = FlightTimeCalculator.formatDurationDisplay(
                        existingDur,
                        showDecimal = existingDur.hasLogbookDecimal()
                    )
                    if (written.originFormat == DurationOriginFormat.DECIMAL && written.originalDecimal != null) {
                        if (existingDur.isEmpty || (!existingDur.isPositive && written.isPositive)) {
                            diffs.add(
                                PhotoFieldDiff(
                                    fieldLabel = label,
                                    reviewField = field,
                                    kind = PhotoFieldDiffKind.COMPLEMENTARY,
                                    existingValue = null,
                                    incomingValue = incDisplay
                                )
                            )
                        } else if (existingDur.hasLogbookDecimal()) {
                            if (abs(written.originalDecimal - existingDur.originalDecimal!!) >= 0.05) {
                                diffs.add(
                                    PhotoFieldDiff(
                                        fieldLabel = label,
                                        reviewField = field,
                                        kind = PhotoFieldDiffKind.DIFFERENT,
                                        existingValue = existDisplay,
                                        incomingValue = incDisplay
                                    )
                                )
                            }
                        } else if (existingDur.minutes != null) {
                            val decMins = FlightTimeCalculator.decimalToMinutes(written.originalDecimal)
                            val existDec = FlightTimeCalculator.minutesToDecimal1(existingDur.minutes)
                            if (abs(decMins - existingDur.minutes) > LogbookValidationEngine.DECIMAL_TOLERANCE_MINUTES &&
                                abs(written.originalDecimal - existDec) >= 0.05
                            ) {
                                diffs.add(
                                    PhotoFieldDiff(
                                        fieldLabel = label,
                                        reviewField = field,
                                        kind = PhotoFieldDiffKind.DIFFERENT,
                                        existingValue = existDisplay,
                                        incomingValue = incDisplay
                                    )
                                )
                            }
                        }
                    } else if (written.originFormat == DurationOriginFormat.HHMM && written.minutes != null) {
                        val existMins = existingDur.minutes
                        if (existingDur.isEmpty || ((existMins ?: 0) == 0 && written.minutes > 0)) {
                            diffs.add(
                                PhotoFieldDiff(
                                    fieldLabel = label,
                                    reviewField = field,
                                    kind = PhotoFieldDiffKind.COMPLEMENTARY,
                                    existingValue = null,
                                    incomingValue = incDisplay
                                )
                            )
                        } else if (written.minutes != (existMins ?: 0)) {
                            diffs.add(
                                PhotoFieldDiff(
                                    fieldLabel = label,
                                    reviewField = field,
                                    kind = PhotoFieldDiffKind.DIFFERENT,
                                    existingValue = existDisplay,
                                    incomingValue = incDisplay
                                )
                            )
                        }
                    }
                }

                checkDuration("Diurno", ReviewField.DAY_DURATION, existing.dayDuration, writtenTotals.diurno)
                checkDuration("Noturno", ReviewField.NIGHT_DURATION, existing.nightDuration, writtenTotals.noturno)
                checkDuration("VFR", ReviewField.VFR_DURATION, existing.vfrDuration, writtenTotals.vfr)
                checkDuration("IFR Real", ReviewField.IFR_REAL_DURATION, existing.ifrRealDuration, writtenTotals.ifrReal)
                checkDuration("Sob-Capota", ReviewField.IFR_HOOD_DURATION, existing.ifrHoodDuration, writtenTotals.ifrSobCapota)
                checkDuration("Total", ReviewField.TOTAL_DURATION, existing.totalDuration, writtenTotals.total)
            }
        }

        return diffs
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
