package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.CalculationBase
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import kotlin.math.abs

data class ExtractedWrittenTotals(
    val diurno: DurationValue? = null,
    val noturno: DurationValue? = null,
    val vfr: DurationValue? = null,
    val ifrReal: DurationValue? = null,
    val ifrSobCapota: DurationValue? = null,
    val total: DurationValue? = null,
    val geminiAlertNote: String? = null
)

data class ValidationWarning(
    val field: String,
    val message: String,
    val isCritical: Boolean = false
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

    private fun validateClockSequence(
        startUtc: String?,
        takeoffUtc: String?,
        landingUtc: String?,
        cutoffUtc: String?,
        geminiNote: String?
    ): List<ValidationWarning> {
        val warnings = mutableListOf<ValidationWarning>()
        geminiNote?.trim()?.takeIf { it.isNotEmpty() }?.let { note ->
            warnings.add(
                ValidationWarning(
                    field = "Leitura OCR",
                    message = "Gemini Vision: $note",
                    isCritical = false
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
                        isCritical = true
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
                            isCritical = true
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
                geminiNote = writtenTotals?.geminiAlertNote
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
                    isCritical = true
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
                    isCritical = true
                )
            )
        }

        val totals = writtenTotals ?: return warnings

        fun checkWrittenAgainstCiv(
            fieldLabel: String,
            written: DurationValue?,
            civMinutes: Int,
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
                        isCritical = criticalIfMismatch
                    )
                )
            }
        }

        checkWrittenAgainstCiv("TOTAL", totals.total, civTotalMin, criticalIfMismatch = true)

        val civDayMin = civFlight.dayDuration.minutes ?: 0
        val civNightMin = civFlight.nightDuration.minutes ?: 0
        val civVfrMin = civFlight.vfrDuration.minutes ?: 0
        val civIfrRealMin = civFlight.ifrRealDuration.minutes ?: 0
        val civIfrHoodMin = civFlight.ifrHoodDuration.minutes ?: 0

        checkWrittenAgainstCiv("Diurno", totals.diurno, civDayMin)
        if (totals.diurno?.minutes == null && totals.noturno?.minutes != null && civDayMin > 0) {
            warnings.add(
                ValidationWarning(
                    field = "Diurno",
                    message = "Diurno não lido na foto, mas a CIV possui ${FlightTimeCalculator.formatMinutesToHhmm(civDayMin)} diurno.",
                    isCritical = false
                )
            )
        }

        checkWrittenAgainstCiv("Noturno", totals.noturno, civNightMin)
        if (totals.noturno?.minutes == null && totals.diurno?.minutes != null && civNightMin > 0) {
            warnings.add(
                ValidationWarning(
                    field = "Noturno",
                    message = "Noturno não lido na foto, mas a CIV possui ${FlightTimeCalculator.formatMinutesToHhmm(civNightMin)} noturno.",
                    isCritical = false
                )
            )
        }

        checkWrittenAgainstCiv("VFR", totals.vfr, civVfrMin)
        checkWrittenAgainstCiv("IFR Real", totals.ifrReal, civIfrRealMin)
        if (totals.ifrReal?.minutes == null && totals.vfr?.minutes != null && civIfrRealMin > 0) {
            warnings.add(
                ValidationWarning(
                    field = "IFR Real",
                    message = "IFR Real não lido na foto, mas a CIV possui ${FlightTimeCalculator.formatMinutesToHhmm(civIfrRealMin)}.",
                    isCritical = false
                )
            )
        }

        checkWrittenAgainstCiv("IFR Capota", totals.ifrSobCapota, civIfrHoodMin)
        if (totals.ifrSobCapota?.minutes == null && (totals.vfr?.minutes != null || totals.ifrReal?.minutes != null) && civIfrHoodMin > 0) {
            warnings.add(
                ValidationWarning(
                    field = "IFR Capota",
                    message = "IFR Capota não lido na foto, mas a CIV possui ${FlightTimeCalculator.formatMinutesToHhmm(civIfrHoodMin)}.",
                    isCritical = false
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
        geminiAlertNote: String? = null
    ): List<ValidationWarning> {
        val warnings = mutableListOf<ValidationWarning>()
        warnings.addAll(
            validateClockSequence(
                startUtc = record.engineStartUtc,
                takeoffUtc = record.takeoffUtc,
                landingUtc = record.landingUtc,
                cutoffUtc = record.engineCutoffUtc,
                geminiNote = geminiAlertNote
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
                        isCritical = true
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
                        isCritical = false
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
                                isCritical = false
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
                                isCritical = false
                            )
                        )
                    }
                }
                if (hasWrittenDay && writtenNightMin == null && deceaNight > DECIMAL_TOLERANCE_MINUTES) {
                    warnings.add(
                        ValidationWarning(
                            field = "Noturno (DECEA)",
                            message = "Noturno em branco, mas o DECEA indica ${FlightTimeCalculator.formatMinutesToHhmm(deceaNight)} noturno (pôr do sol ${deceaDestSunsetUtc}Z).",
                            isCritical = false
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
                        isCritical = false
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
                        isCritical = false
                    )
                )
            }
        }

        return warnings
    }
}
