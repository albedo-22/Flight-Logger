package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.CalculationBase
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

enum class ReviewField {
    DATE,
    AIRCRAFT_REGISTRATION,
    AIRCRAFT_MODEL,
    ORIGIN_ICAO,
    DESTINATION_ICAO,
    ENGINE_START_UTC,
    TAKEOFF_UTC,
    LANDING_UTC,
    ENGINE_CUTOFF_UTC,
    DAY_DURATION,
    NIGHT_DURATION,
    TOTAL_DURATION,
    NAVIGATION_DURATION,
    VFR_DURATION,
    IFR_REAL_DURATION,
    IFR_HOOD_DURATION,
    FUEL_TOTAL,
    POB,
    CARGO,
    LANDINGS,
    CYCLES,
    NATUREZA,
    LOGBOOK_NUMBER,
    LOGBOOK_PAGE,
    LOGBOOK_LINE,
    MAINTENANCE_NEXT_TYPE,
    MAINTENANCE_NEXT_AT,
    MAINTENANCE_REMAINING
}

data class ExtractedWrittenTotals(
    val diurno: DurationValue? = null,
    val noturno: DurationValue? = null,
    val vfr: DurationValue? = null,
    val ifrReal: DurationValue? = null,
    val ifrSobCapota: DurationValue? = null,
    val total: DurationValue? = null,
    val geminiAlertNote: String? = null,
    val geminiAlertFields: Set<ReviewField> = emptySet()
)

data class ValidationWarning(
    val field: String,
    val message: String,
    val isCritical: Boolean = false,
    val affectedFields: Set<ReviewField> = emptySet()
)

object LogbookValidationEngine {

    /** 0.1 h = 6 min -> half-step rounding tolerance is +/- 3 min. */
    const val DECIMAL_TOLERANCE_MINUTES = 3

    private fun toleranceFor(dur: DurationValue): Int =
        if (dur.originFormat == DurationOriginFormat.DECIMAL) DECIMAL_TOLERANCE_MINUTES else 0

    private fun formatSignedDiff(diffMinutes: Int): String =
        if (diffMinutes >= 0) "+$diffMinutes min" else "$diffMinutes min"

    private fun writtenMinutesForComparison(dur: DurationValue): Int? = when (dur.originFormat) {
        DurationOriginFormat.DECIMAL -> dur.originalDecimal?.let { FlightTimeCalculator.decimalToMinutes(it) } ?: dur.minutes
        DurationOriginFormat.HHMM -> dur.minutes
        DurationOriginFormat.CALCULATED -> null
    }

    private fun formatWritten(dur: DurationValue): String {
        return if (dur.originFormat == DurationOriginFormat.DECIMAL && dur.originalDecimal != null) {
            val decMinutes = FlightTimeCalculator.decimalToMinutes(dur.originalDecimal)
            "${FlightTimeCalculator.formatDecimal1(dur.originalDecimal)} (${FlightTimeCalculator.formatMinutesToHhmm(decMinutes)})"
        } else {
            FlightTimeCalculator.formatMinutesToHhmm(dur.minutes)
        }
    }

    private fun tolNote(toleranceMinutes: Int): String =
        if (toleranceMinutes > 0) " (tolerância ±$toleranceMinutes min)" else ""

    private fun stripAccents(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        return decomposed.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
    }

    private fun mapExplicitAlertKey(rawKey: String): ReviewField? {
        val normalized = stripAccents(rawKey.trim().lowercase(Locale.US))
            .replace(Regex("[^a-z0-9]"), "")
        return when (normalized) {
            "data", "date" -> ReviewField.DATE
            "marcas", "matricula" -> ReviewField.AIRCRAFT_REGISTRATION
            "modelo" -> ReviewField.AIRCRAFT_MODEL
            "origemicao", "origem" -> ReviewField.ORIGIN_ICAO
            "destinoicao", "destino" -> ReviewField.DESTINATION_ICAO
            "partidautc", "partida", "acionamento", "acion", "enginestartutc" -> ReviewField.ENGINE_START_UTC
            "decolagemutc", "decolagem", "decol", "takeoffutc" -> ReviewField.TAKEOFF_UTC
            "pousoutc", "pouso", "landingutc" -> ReviewField.LANDING_UTC
            "corteutc", "corte", "enginecutoffutc" -> ReviewField.ENGINE_CUTOFF_UTC
            "diurno" -> ReviewField.DAY_DURATION
            "noturno" -> ReviewField.NIGHT_DURATION
            "total" -> ReviewField.TOTAL_DURATION
            "navegacao" -> ReviewField.NAVIGATION_DURATION
            "vfr" -> ReviewField.VFR_DURATION
            "ifrreal", "ifr" -> ReviewField.IFR_REAL_DURATION
            "ifrsobcapota", "sobcapota", "capota" -> ReviewField.IFR_HOOD_DURATION
            "combustiveltotal", "combustivel" -> ReviewField.FUEL_TOTAL
            "pob" -> ReviewField.POB
            "carga" -> ReviewField.CARGO
            "pousos" -> ReviewField.LANDINGS
            "ciclos" -> ReviewField.CYCLES
            "natureza" -> ReviewField.NATUREZA
            "diarionumero", "diario" -> ReviewField.LOGBOOK_NUMBER
            "paginanumero", "pagina" -> ReviewField.LOGBOOK_PAGE
            "linhanumero", "linha" -> ReviewField.LOGBOOK_LINE
            "tipoproximamanutencao", "proximamanutencao" -> ReviewField.MAINTENANCE_NEXT_TYPE
            "horasproximamanutencao", "celulaprox" -> ReviewField.MAINTENANCE_NEXT_AT
            "manutencaodisponivel", "manutdisp" -> ReviewField.MAINTENANCE_REMAINING
            else -> null
        }
    }

    private fun matchKeywordFields(normalizedText: String): Set<ReviewField> {
        val matched = mutableSetOf<ReviewField>()
        if (Regex("\\b(corte|corteutc)\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.ENGINE_CUTOFF_UTC)
        if (Regex("\\b(acionamento|acion\\.?|partida|partidautc)\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.ENGINE_START_UTC)
        if (Regex("\\b(decolagem|decol\\.?|decolagemutc)\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.TAKEOFF_UTC)
        if (Regex("\\b(pouso|pousoutc)\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.LANDING_UTC)
        if (Regex("\\bpousos\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.LANDINGS)
        if (Regex("\\bciclos?\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.CYCLES)
        if (Regex("\\bdiurno\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.DAY_DURATION)
        if (Regex("\\bnoturno\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.NIGHT_DURATION)
        if (Regex("\\btotal\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.TOTAL_DURATION)
        if (Regex("\\bnavegacao\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.NAVIGATION_DURATION)
        if (Regex("\\bvfr\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.VFR_DURATION)
        val hasHood = Regex("\\b(sob[\\s-]?capota|capota|ifrsobcapota)\\b").containsMatchIn(normalizedText)
        if (hasHood) matched.add(ReviewField.IFR_HOOD_DURATION)
        if (Regex("\\b(ifr\\s*real|ifrreal)\\b").containsMatchIn(normalizedText) ||
            (!hasHood && Regex("\\bifr\\b").containsMatchIn(normalizedText))
        ) {
            matched.add(ReviewField.IFR_REAL_DURATION)
        }
        if (Regex("\\bcombustivel\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.FUEL_TOTAL)
        if (Regex("\\bpob\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.POB)
        if (Regex("\\bcarga\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.CARGO)
        if (Regex("\\bnatureza\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.NATUREZA)
        if (Regex("\\borigem\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.ORIGIN_ICAO)
        if (Regex("\\bdestino\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.DESTINATION_ICAO)
        if (Regex("\\bdata\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.DATE)
        if (Regex("\\b(matricula|marcas)\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.AIRCRAFT_REGISTRATION)
        if (Regex("\\bmodelo\\b").containsMatchIn(normalizedText)) matched.add(ReviewField.AIRCRAFT_MODEL)
        return matched
    }

    fun inferAffectedFieldsFromGeminiAlert(
        note: String?,
        explicitKeys: List<String>? = null
    ): Set<ReviewField> {
        val explicitMapped = explicitKeys.orEmpty()
            .mapNotNull { mapExplicitAlertKey(it) }
            .toSet()
        if (explicitMapped.isNotEmpty()) return explicitMapped

        val cleanNote = note?.trim()?.takeIf { it.isNotEmpty() } ?: return emptySet()
        val normalizedFull = stripAccents(cleanNote.lowercase(Locale.US))
        val contextSplitRegex = Regex("\\b(considerando|levando em conta|baseado|comparado|em relacao|tendo em vista)\\b")
        val splitMatch = contextSplitRegex.find(normalizedFull)
        val primaryClause = if (splitMatch != null) {
            normalizedFull.substring(0, splitMatch.range.first)
        } else {
            normalizedFull
        }

        val primaryMatched = matchKeywordFields(primaryClause)
        return primaryMatched.ifEmpty { matchKeywordFields(normalizedFull) }
    }

    private fun validateClockSequence(
        startUtc: String?,
        takeoffUtc: String?,
        landingUtc: String?,
        cutoffUtc: String?,
        geminiNote: String?,
        geminiAlertFields: Set<ReviewField> = emptySet()
    ): List<ValidationWarning> {
        val warnings = mutableListOf<ValidationWarning>()
        geminiNote?.trim()?.takeIf { it.isNotEmpty() }?.let { note ->
            val affected = geminiAlertFields.ifEmpty { inferAffectedFieldsFromGeminiAlert(note) }
            warnings.add(
                ValidationWarning(
                    field = "Leitura OCR",
                    message = "Gemini Vision: $note",
                    isCritical = false,
                    affectedFields = affected
                )
            )
        }

        val start = FlightTimeCalculator.normalizeClockHhmm(startUtc)
        val takeoff = FlightTimeCalculator.normalizeClockHhmm(takeoffUtc)
        val landing = FlightTimeCalculator.normalizeClockHhmm(landingUtc)
        val cutoff = FlightTimeCalculator.normalizeClockHhmm(cutoffUtc)

        if (start != null && cutoff != null) {
            val totalMin = FlightTimeCalculator.durationMinutesUtc(start, cutoff)
            if (totalMin != null && (totalMin == 0 || totalMin > 16 * 60)) {
                warnings.add(
                    ValidationWarning(
                        field = "Horários",
                        message = "Horários Acion. ($start) → Corte ($cutoff) resultam em ${FlightTimeCalculator.formatMinutesToHhmm(totalMin)}; verifique possível erro de leitura.",
                        isCritical = true,
                        affectedFields = setOf(ReviewField.ENGINE_START_UTC, ReviewField.ENGINE_CUTOFF_UTC)
                    )
                )
            } else if (takeoff != null && landing != null && totalMin != null && totalMin in 1..(16 * 60)) {
                val d1 = FlightTimeCalculator.durationMinutesUtc(start, takeoff)
                val d2 = FlightTimeCalculator.durationMinutesUtc(takeoff, landing)
                val d3 = FlightTimeCalculator.durationMinutesUtc(landing, cutoff)
                if (d1 != null && d2 != null && d3 != null && (d1 + d2 + d3) != totalMin) {
                    warnings.add(
                        ValidationWarning(
                            field = "Sequência",
                            message = "Sequência de horários incoerente (Acion. $start · Decol. $takeoff · Pouso $landing · Corte $cutoff). Verifique se algum dígito foi lido errado.",
                            isCritical = true,
                            affectedFields = setOf(
                                ReviewField.ENGINE_START_UTC,
                                ReviewField.TAKEOFF_UTC,
                                ReviewField.LANDING_UTC,
                                ReviewField.ENGINE_CUTOFF_UTC
                            )
                        )
                    )
                }
            }
        }
        return warnings
    }

    /**
     * Validates a logbook photo row matched against an existing immutable CIV record.
     * - Clock intervals (Acion.->Corte vs Total, Decol.->Pouso vs Navegação) must match CIV minute-by-minute.
     * - Written logbook totals compare strictly (0 min) for HH:MM or +/- 3 min per field for DECIMAL.
     * Never modifies the CIV record.
     */
    fun validateAgainstCiv(
        civFlight: FlightRecord,
        patch: LogbookEnrichmentPatch,
        writtenTotals: ExtractedWrittenTotals?
    ): List<ValidationWarning> {
        if (civFlight.isSimulatorOnly()) return emptyList()

        val warnings = mutableListOf<ValidationWarning>()
        warnings.addAll(
            validateClockSequence(
                startUtc = patch.engineStartUtc,
                takeoffUtc = patch.takeoffUtc,
                landingUtc = patch.landingUtc,
                cutoffUtc = patch.engineCutoffUtc,
                geminiNote = writtenTotals?.geminiAlertNote,
                geminiAlertFields = writtenTotals?.geminiAlertFields.orEmpty()
            )
        )

        val civTotalMin = civFlight.effectiveTotalMinutes()
        val clockTotalMin = FlightTimeCalculator.calculateTotalMinutes(patch.engineStartUtc, patch.engineCutoffUtc)
        if (clockTotalMin != null && civTotalMin > 0 && clockTotalMin != civTotalMin) {
            val diff = clockTotalMin - civTotalMin
            warnings.add(
                ValidationWarning(
                    field = "Acion. → Corte",
                    message = "Acion.→Corte (${FlightTimeCalculator.formatMinutesToHhmm(clockTotalMin)}) diverge do Total na CIV (${FlightTimeCalculator.formatMinutesToHhmm(civTotalMin)}) em ${formatSignedDiff(diff)}.",
                    isCritical = true,
                    affectedFields = setOf(ReviewField.ENGINE_START_UTC, ReviewField.ENGINE_CUTOFF_UTC)
                )
            )
        }

        val civNavMin = civFlight.navigationDuration.minutes ?: 0
        val clockNavMin = FlightTimeCalculator.calculateNavigationMinutes(
            civFlight.originIcao,
            civFlight.destinationIcao,
            patch.takeoffUtc,
            patch.landingUtc
        )
        if (clockNavMin != null && civNavMin > 0 && clockNavMin != civNavMin) {
            val diff = clockNavMin - civNavMin
            warnings.add(
                ValidationWarning(
                    field = "Decol. → Pouso",
                    message = "Decol.→Pouso (${FlightTimeCalculator.formatMinutesToHhmm(clockNavMin)}) diverge da Navegação na CIV (${FlightTimeCalculator.formatMinutesToHhmm(civNavMin)}) em ${formatSignedDiff(diff)}.",
                    isCritical = true,
                    affectedFields = setOf(ReviewField.TAKEOFF_UTC, ReviewField.LANDING_UTC)
                )
            )
        }

        val totals = writtenTotals ?: return warnings

        fun checkWrittenAgainstCiv(
            fieldLabel: String,
            written: DurationValue?,
            civMinutes: Int,
            affectedField: ReviewField,
            criticalIfMismatch: Boolean = false
        ) {
            val wMin = written?.minutes ?: return
            val tol = toleranceFor(written)
            val diff = wMin - civMinutes
            if (abs(diff) > tol) {
                warnings.add(
                    ValidationWarning(
                        field = fieldLabel,
                        message = "$fieldLabel da foto (${formatWritten(written)}) diverge da CIV (${FlightTimeCalculator.formatMinutesToHhmm(civMinutes)}) em ${formatSignedDiff(diff)}${tolNote(tol)}.",
                        isCritical = criticalIfMismatch,
                        affectedFields = setOf(affectedField)
                    )
                )
            }
        }

        checkWrittenAgainstCiv("TOTAL", totals.total, civTotalMin, ReviewField.TOTAL_DURATION, criticalIfMismatch = true)

        val civDayMin = civFlight.dayDuration.minutes ?: 0
        val civNightMin = civFlight.nightDuration.minutes ?: 0
        val civVfrMin = civFlight.vfrDuration.minutes ?: 0
        val civIfrRealMin = civFlight.ifrRealDuration.minutes ?: 0
        val civIfrHoodMin = civFlight.ifrHoodDuration.minutes ?: 0

        checkWrittenAgainstCiv("Diurno", totals.diurno, civDayMin, ReviewField.DAY_DURATION)
        if (totals.diurno?.minutes == null && totals.noturno?.minutes != null && civDayMin > 0) {
            warnings.add(
                ValidationWarning(
                    field = "Diurno",
                    message = "Diurno não lido na foto, mas a CIV possui ${FlightTimeCalculator.formatMinutesToHhmm(civDayMin)} diurno.",
                    isCritical = false,
                    affectedFields = setOf(ReviewField.DAY_DURATION)
                )
            )
        }

        checkWrittenAgainstCiv("Noturno", totals.noturno, civNightMin, ReviewField.NIGHT_DURATION)
        if (totals.noturno?.minutes == null && totals.diurno?.minutes != null && civNightMin > 0) {
            warnings.add(
                ValidationWarning(
                    field = "Noturno",
                    message = "Noturno não lido na foto, mas a CIV possui ${FlightTimeCalculator.formatMinutesToHhmm(civNightMin)} noturno.",
                    isCritical = false,
                    affectedFields = setOf(ReviewField.NIGHT_DURATION)
                )
            )
        }

        checkWrittenAgainstCiv("VFR", totals.vfr, civVfrMin, ReviewField.VFR_DURATION)
        checkWrittenAgainstCiv("IFR Real", totals.ifrReal, civIfrRealMin, ReviewField.IFR_REAL_DURATION)
        if (totals.ifrReal?.minutes == null && totals.vfr?.minutes != null && civIfrRealMin > 0) {
            warnings.add(
                ValidationWarning(
                    field = "IFR Real",
                    message = "IFR Real não lido na foto, mas a CIV possui ${FlightTimeCalculator.formatMinutesToHhmm(civIfrRealMin)}.",
                    isCritical = false,
                    affectedFields = setOf(ReviewField.IFR_REAL_DURATION)
                )
            )
        }

        checkWrittenAgainstCiv("IFR Capota", totals.ifrSobCapota, civIfrHoodMin, ReviewField.IFR_HOOD_DURATION)
        if (totals.ifrSobCapota?.minutes == null && (totals.vfr?.minutes != null || totals.ifrReal?.minutes != null) && civIfrHoodMin > 0) {
            warnings.add(
                ValidationWarning(
                    field = "IFR Capota",
                    message = "IFR Capota não lido na foto, mas a CIV possui ${FlightTimeCalculator.formatMinutesToHhmm(civIfrHoodMin)}.",
                    isCritical = false,
                    affectedFields = setOf(ReviewField.IFR_HOOD_DURATION)
                )
            )
        }

        return warnings
    }

    /**
     * Validates a new (not yet on CIV) logbook flight by cross-checking:
     * - Clock sequence (Acion. -> Decol. -> Pouso -> Corte)
     * - TOTAL vs Acion.->Corte
     * - Diurno + Noturno vs base interval and DECEA sunrise/sunset (when manually written in logbook)
     * - VFR + IFR Real vs base interval, and IFR Sob-Capota ceiling
     * Uses 0 min tolerance for HH:MM and +/- 3 min per decimal field.
     */
    fun validateNewFlight(
        record: FlightRecord,
        calculationBase: CalculationBase,
        deceaOriginSunriseUtc: String?,
        deceaDestSunsetUtc: String?,
        geminiAlertNote: String? = null,
        geminiAlertFields: Set<ReviewField> = emptySet()
    ): List<ValidationWarning> {
        val warnings = mutableListOf<ValidationWarning>()
        warnings.addAll(
            validateClockSequence(
                startUtc = record.engineStartUtc,
                takeoffUtc = record.takeoffUtc,
                landingUtc = record.landingUtc,
                cutoffUtc = record.engineCutoffUtc,
                geminiNote = geminiAlertNote,
                geminiAlertFields = geminiAlertFields
            )
        )

        val clockTotalMin = FlightTimeCalculator.calculateTotalMinutes(record.engineStartUtc, record.engineCutoffUtc)
        val baseInterval = FlightTimeCalculator.selectBaseInterval(
            calculationBase,
            record.engineStartUtc,
            record.takeoffUtc,
            record.landingUtc,
            record.engineCutoffUtc
        )
        val baseMin = baseInterval?.let { FlightTimeCalculator.durationMinutesUtc(it.first, it.second) }
        val baseLabel = if (calculationBase == CalculationBase.TAKEOFF_TO_LANDING) "Decol.→Pouso" else "Acion.→Corte"

        val totalMin = writtenMinutesForComparison(record.totalDuration)
        if (totalMin != null && clockTotalMin != null) {
            val tol = toleranceFor(record.totalDuration)
            val diff = totalMin - clockTotalMin
            if (abs(diff) > tol) {
                warnings.add(
                    ValidationWarning(
                        field = "TOTAL",
                        message = "TOTAL (${formatWritten(record.totalDuration)}) diverge de Acion.→Corte (${FlightTimeCalculator.formatMinutesToHhmm(clockTotalMin)}) em ${formatSignedDiff(diff)}${tolNote(tol)}.",
                        isCritical = true,
                        affectedFields = setOf(ReviewField.TOTAL_DURATION)
                    )
                )
            }
        }

        val writtenDayMin = writtenMinutesForComparison(record.dayDuration)
        val writtenNightMin = writtenMinutesForComparison(record.nightDuration)
        val hasWrittenDay = writtenDayMin != null
        val hasWrittenNight = writtenNightMin != null
        if (baseMin != null && (hasWrittenDay || hasWrittenNight)) {
            val decimalCount = listOf(record.dayDuration, record.nightDuration)
                .count { writtenMinutesForComparison(it) != null && it.originFormat == DurationOriginFormat.DECIMAL }
            val tol = decimalCount * DECIMAL_TOLERANCE_MINUTES
            val sumDN = (writtenDayMin ?: 0) + (writtenNightMin ?: 0)
            val diff = sumDN - baseMin
            if (abs(diff) > tol) {
                warnings.add(
                    ValidationWarning(
                        field = "Diurno/Noturno",
                        message = "Diurno + Noturno (${FlightTimeCalculator.formatMinutesToHhmm(sumDN)}) diverge de $baseLabel (${FlightTimeCalculator.formatMinutesToHhmm(baseMin)}) em ${formatSignedDiff(diff)}${tolNote(tol)}.",
                        isCritical = false,
                        affectedFields = setOf(ReviewField.DAY_DURATION, ReviewField.NIGHT_DURATION)
                    )
                )
            }
        }

        if (baseInterval != null && deceaOriginSunriseUtc != null && deceaDestSunsetUtc != null) {
            val split = FlightTimeCalculator.calculateDayNightMinutes(
                baseInterval.first,
                baseInterval.second,
                deceaOriginSunriseUtc,
                deceaDestSunsetUtc
            )
            if (split != null) {
                val (deceaDay, deceaNight) = split
                if (hasWrittenDay) {
                    val dayMin = writtenDayMin
                    val tol = toleranceFor(record.dayDuration)
                    val diff = dayMin - deceaDay
                    if (abs(diff) > tol) {
                        warnings.add(
                            ValidationWarning(
                                field = "Diurno (DECEA)",
                                message = "Diurno (${formatWritten(record.dayDuration)}) diverge do cálculo DECEA (${FlightTimeCalculator.formatMinutesToHhmm(deceaDay)}, pôr ${deceaDestSunsetUtc}Z) em ${formatSignedDiff(diff)}${tolNote(tol)}.",
                                isCritical = false,
                                affectedFields = setOf(ReviewField.DAY_DURATION)
                            )
                        )
                    }
                }
                if (hasWrittenNight) {
                    val nightMin = writtenNightMin
                    val tol = toleranceFor(record.nightDuration)
                    val diff = nightMin - deceaNight
                    if (abs(diff) > tol) {
                        warnings.add(
                            ValidationWarning(
                                field = "Noturno (DECEA)",
                                message = "Noturno (${formatWritten(record.nightDuration)}) diverge do cálculo DECEA (${FlightTimeCalculator.formatMinutesToHhmm(deceaNight)}) em ${formatSignedDiff(diff)}${tolNote(tol)}.",
                                isCritical = false,
                                affectedFields = setOf(ReviewField.NIGHT_DURATION)
                            )
                        )
                    }
                }
                if (hasWrittenDay && writtenNightMin == null && deceaNight > DECIMAL_TOLERANCE_MINUTES) {
                    warnings.add(
                        ValidationWarning(
                            field = "Noturno (DECEA)",
                            message = "Noturno em branco, mas o DECEA indica ${FlightTimeCalculator.formatMinutesToHhmm(deceaNight)} noturno (pôr do sol ${deceaDestSunsetUtc}Z).",
                            isCritical = false,
                            affectedFields = setOf(ReviewField.NIGHT_DURATION)
                        )
                    )
                }
            }
        }

        val writtenVfrMin = writtenMinutesForComparison(record.vfrDuration)
        val writtenIfrRealMin = writtenMinutesForComparison(record.ifrRealDuration)
        val hasWrittenVfr = writtenVfrMin != null
        val hasWrittenIfrReal = writtenIfrRealMin != null
        if (baseMin != null && (hasWrittenVfr || hasWrittenIfrReal)) {
            val decimalCount = listOf(record.vfrDuration, record.ifrRealDuration)
                .count { writtenMinutesForComparison(it) != null && it.originFormat == DurationOriginFormat.DECIMAL }
            val tol = decimalCount * DECIMAL_TOLERANCE_MINUTES
            val sumRule = (writtenVfrMin ?: 0) + (writtenIfrRealMin ?: 0)
            val diff = sumRule - baseMin
            if (abs(diff) > tol) {
                warnings.add(
                    ValidationWarning(
                        field = "VFR/IFR",
                        message = "VFR + IFR (${FlightTimeCalculator.formatMinutesToHhmm(sumRule)}) diverge de $baseLabel (${FlightTimeCalculator.formatMinutesToHhmm(baseMin)}) em ${formatSignedDiff(diff)}${tolNote(tol)}.",
                        isCritical = false,
                        affectedFields = setOf(ReviewField.VFR_DURATION, ReviewField.IFR_REAL_DURATION)
                    )
                )
            }
        }

        val hoodMin = writtenMinutesForComparison(record.ifrHoodDuration)
        if (baseMin != null && hoodMin != null) {
            val tol = toleranceFor(record.ifrHoodDuration)
            if (hoodMin > baseMin + tol) {
                warnings.add(
                    ValidationWarning(
                        field = "IFR Capota",
                        message = "IFR Capota (${formatWritten(record.ifrHoodDuration)}) excede $baseLabel (${FlightTimeCalculator.formatMinutesToHhmm(baseMin)}).",
                        isCritical = false,
                        affectedFields = setOf(ReviewField.IFR_HOOD_DURATION)
                    )
                )
            }
        }

        return warnings
    }
}
