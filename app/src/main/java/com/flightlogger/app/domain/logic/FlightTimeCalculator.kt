package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.CalculationBase
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRule
import com.flightlogger.app.domain.model.RuleTransition
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

object FlightTimeCalculator {

    private const val MINUTES_PER_DAY = 1440
    private const val EARTH_RADIUS_NM = 3440.0695
    private val DISPLAY_DATE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm")

    fun formatNowBrDateTime(): String = LocalDateTime.now().format(DISPLAY_DATE_TIME_FORMATTER)

    fun formatIsoDateBr(isoDate: String): String {
        val parts = isoDate.split("-")
        return if (parts.size == 3) "${parts[2]}/${parts[1]}/${parts[0]}" else isoDate
    }

    fun parseHhmmToMinutes(raw: String?): Int? {
        val clean = raw?.trim()?.replace("Z", "", ignoreCase = true) ?: return null
        if (clean.isEmpty() || clean == "-") return null
        val parts = clean.split(":")
        if (parts.size != 2) return null
        val h = parts[0].toIntOrNull() ?: return null
        val m = parts[1].toIntOrNull() ?: return null
        if (h < 0 || m < 0 || m >= 60) return null
        return h * 60 + m
    }

    fun normalizeClockHhmm(raw: String?): String? {
        val clean = raw?.trim()?.replace("Z", "", ignoreCase = true)?.replace(" ", "") ?: return null
        if (clean.isEmpty() || clean == "-") return null
        val digitsOnly = clean.filter { it.isDigit() }
        return when {
            clean.contains(":") -> {
                val parts = clean.split(":")
                if (parts.size != 2) return null
                val h = parts[0].toIntOrNull() ?: return null
                val m = parts[1].toIntOrNull() ?: return null
                if (h !in 0..23 || m !in 0..59) null
                else String.format(Locale.US, "%02d:%02d", h, m)
            }
            digitsOnly.length == 4 -> {
                val h = digitsOnly.substring(0, 2).toIntOrNull() ?: return null
                val m = digitsOnly.substring(2, 4).toIntOrNull() ?: return null
                if (h !in 0..23 || m !in 0..59) null
                else String.format(Locale.US, "%02d:%02d", h, m)
            }
            else -> null
        }
    }

    fun parseDurationText(raw: String?, defaultFormatIfCalculated: DurationOriginFormat = DurationOriginFormat.DECIMAL): DurationValue? {
        val clean = raw?.trim() ?: return null
        if (clean.isEmpty() || clean == "-" || clean == "—") return null
        return if (clean.contains(":")) {
            val mins = parseHhmmToMinutes(clean) ?: return null
            DurationValue(
                minutes = mins,
                originalDecimal = minutesToDecimal1(mins),
                originFormat = DurationOriginFormat.HHMM
            )
        } else {
            val dec = clean.replace(",", ".").toDoubleOrNull() ?: return null
            val roundedDec = round1(dec)
            DurationValue(
                minutes = decimalToMinutes(roundedDec),
                originalDecimal = roundedDec,
                originFormat = defaultFormatIfCalculated
            )
        }
    }

    fun formatMinutesToHhmm(minutes: Int?): String {
        val m = (minutes ?: 0).coerceAtLeast(0)
        val hours = m / 60
        val rem = m % 60
        return String.format(Locale.US, "%02d:%02d", hours, rem)
    }

    fun minutesToDecimal1(minutes: Int?): Double {
        val m = (minutes ?: 0).coerceAtLeast(0)
        return ((m.toLong() + 2L) / 6L) / 10.0
    }

    fun decimalToMinutes(decimalHours: Double): Int {
        return (decimalHours.coerceAtLeast(0.0) * 60.0).roundToInt()
    }

    fun formatDecimal1(decimalHours: Double?): String {
        val value = round1((decimalHours ?: 0.0).coerceAtLeast(0.0))
        return String.format(Locale.US, "%.1f", value)
    }

    fun formatDurationDisplay(value: DurationValue, showDecimal: Boolean): String {
        if (value.isEmpty) return "00:00".takeIf { !showDecimal } ?: "0.0"
        return if (showDecimal) {
            val dec = if (value.hasLogbookDecimal()) {
                value.originalDecimal
            } else {
                value.minutes?.let { minutesToDecimal1(it) } ?: value.originalDecimal
            }
            formatDecimal1(dec)
        } else {
            val mins = value.minutes ?: value.originalDecimal?.let { decimalToMinutes(it) } ?: 0
            formatMinutesToHhmm(mins)
        }
    }

    fun calculatedDuration(minutes: Int): DurationValue = DurationValue(
        minutes = minutes,
        originalDecimal = minutesToDecimal1(minutes),
        originFormat = DurationOriginFormat.CALCULATED
    )

    fun combineExactWithWritten(exactMinutes: Int?, written: DurationValue?): DurationValue {
        if (written == null) {
            return exactMinutes?.let { calculatedDuration(it) } ?: DurationValue()
        }
        return if (written.originFormat == DurationOriginFormat.DECIMAL && written.originalDecimal != null) {
            DurationValue(
                minutes = exactMinutes ?: written.minutes,
                originalDecimal = written.originalDecimal,
                originFormat = DurationOriginFormat.DECIMAL
            )
        } else {
            val mins = exactMinutes ?: written.minutes
            DurationValue(
                minutes = mins,
                originalDecimal = mins?.let { minutesToDecimal1(it) },
                originFormat = DurationOriginFormat.HHMM
            )
        }
    }

    fun updateDurationFromClockMinutes(exactMinutes: Int, current: DurationValue): DurationValue {
        return if (current.hasLogbookDecimal()) {
            current.copy(minutes = exactMinutes)
        } else {
            calculatedDuration(exactMinutes)
        }
    }

    fun parseDurationInputPreservingDual(raw: String, existing: DurationValue): DurationValue? {
        val clean = raw.trim()
        if (clean.isEmpty() || clean == "-" || clean == "—") return DurationValue()
        return if (clean.contains(":")) {
            val mins = parseHhmmToMinutes(clean) ?: return null
            if (existing.hasLogbookDecimal()) {
                DurationValue(
                    minutes = mins,
                    originalDecimal = existing.originalDecimal,
                    originFormat = DurationOriginFormat.DECIMAL
                )
            } else {
                DurationValue(
                    minutes = mins,
                    originalDecimal = minutesToDecimal1(mins),
                    originFormat = DurationOriginFormat.HHMM
                )
            }
        } else {
            val dec = clean.replace(",", ".").toDoubleOrNull() ?: return null
            val roundedDec = round1(dec)
            DurationValue(
                minutes = existing.minutes ?: decimalToMinutes(roundedDec),
                originalDecimal = roundedDec,
                originFormat = DurationOriginFormat.DECIMAL
            )
        }
    }

    fun round1(value: Double): Double = (value * 10.0).roundToInt() / 10.0

    fun round2(value: Double): Double = (value * 100.0).roundToInt() / 100.0

    fun durationMinutesUtc(startHhmm: String?, endHhmm: String?): Int? {
        val s = parseHhmmToMinutes(normalizeClockHhmm(startHhmm)) ?: return null
        val e = parseHhmmToMinutes(normalizeClockHhmm(endHhmm)) ?: return null
        return if (e >= s) e - s else (e + MINUTES_PER_DAY) - s
    }

    fun selectBaseInterval(
        base: CalculationBase,
        engineStartUtc: String?,
        takeoffUtc: String?,
        landingUtc: String?,
        engineCutoffUtc: String?
    ): Pair<String, String>? {
        val start = when (base) {
            CalculationBase.ENGINE_START_TO_CUTOFF -> normalizeClockHhmm(engineStartUtc) ?: normalizeClockHhmm(takeoffUtc)
            CalculationBase.TAKEOFF_TO_LANDING -> normalizeClockHhmm(takeoffUtc) ?: normalizeClockHhmm(engineStartUtc)
        } ?: return null

        val end = when (base) {
            CalculationBase.ENGINE_START_TO_CUTOFF -> normalizeClockHhmm(engineCutoffUtc) ?: normalizeClockHhmm(landingUtc)
            CalculationBase.TAKEOFF_TO_LANDING -> normalizeClockHhmm(landingUtc) ?: normalizeClockHhmm(engineCutoffUtc)
        } ?: return null

        return start to end
    }

    /**
     * TOTAL flight time is ALWAYS calculated from engine start (acionamento) to engine cutoff (corte).
     */
    fun calculateTotalMinutes(engineStartUtc: String?, engineCutoffUtc: String?): Int? {
        return durationMinutesUtc(engineStartUtc, engineCutoffUtc)
    }

    /**
     * Navigation time is ALWAYS calculated from takeoff (decolagem) to landing (pouso),
     * or 0 when origin == destination (local flight).
     */
    fun calculateNavigationMinutes(
        originIcao: String,
        destinationIcao: String,
        takeoffUtc: String?,
        landingUtc: String?
    ): Int? {
        val orig = originIcao.trim().uppercase(Locale.US)
        val dest = destinationIcao.trim().uppercase(Locale.US)
        if (orig.isNotEmpty() && orig == dest) return 0
        return durationMinutesUtc(takeoffUtc, landingUtc)
    }

    /**
     * Rule:
     * - Time before origin sunrise UTC is Night.
     * - Time after destination sunset UTC is Night.
     * - Everything in between is Day.
     * Handles UTC midnight wraparound cleanly on a 48h minute timeline.
     */
    fun calculateDayNightMinutes(
        intervalStartUtc: String,
        intervalEndUtc: String,
        originSunriseUtc: String,
        destSunsetUtc: String
    ): Pair<Int, Int>? {
        val startMin = parseHhmmToMinutes(normalizeClockHhmm(intervalStartUtc)) ?: return null
        val totalDuration = durationMinutesUtc(intervalStartUtc, intervalEndUtc) ?: return null
        val endMin = startMin + totalDuration

        val sunriseMin = parseHhmmToMinutes(normalizeClockHhmm(originSunriseUtc)) ?: return null
        val sunsetMin = parseHhmmToMinutes(normalizeClockHhmm(destSunsetUtc)) ?: return null

        val daylightWindows = if (sunsetMin >= sunriseMin) {
            listOf(
                sunriseMin to sunsetMin,
                (sunriseMin + MINUTES_PER_DAY) to (sunsetMin + MINUTES_PER_DAY)
            )
        } else {
            // Timezones where sunset UTC occurs after 00:00Z relative to sunrise UTC
            listOf(
                (sunriseMin - MINUTES_PER_DAY) to sunsetMin,
                sunriseMin to (sunsetMin + MINUTES_PER_DAY),
                (sunriseMin + MINUTES_PER_DAY) to (sunsetMin + 2 * MINUTES_PER_DAY)
            )
        }

        var dayMinutes = 0
        for ((wStart, wEnd) in daylightWindows) {
            val overlapStart = max(startMin, wStart)
            val overlapEnd = min(endMin, wEnd)
            if (overlapEnd > overlapStart) {
                dayMinutes += (overlapEnd - overlapStart)
            }
        }
        dayMinutes = dayMinutes.coerceIn(0, totalDuration)
        val nightMinutes = totalDuration - dayMinutes
        return dayMinutes to nightMinutes
    }

    fun calculateVfrIfrMinutes(
        intervalStartUtc: String,
        intervalEndUtc: String,
        initialRule: FlightRule,
        transitions: List<RuleTransition>
    ): Pair<Int, Int>? {
        val startMin = parseHhmmToMinutes(normalizeClockHhmm(intervalStartUtc)) ?: return null
        val totalDuration = durationMinutesUtc(intervalStartUtc, intervalEndUtc) ?: return null
        val endMin = startMin + totalDuration

        val normalizedTransitions = transitions.mapNotNull { t ->
            val rawMin = parseHhmmToMinutes(normalizeClockHhmm(t.timeUtc)) ?: return@mapNotNull null
            val adjusted = if (rawMin < startMin && rawMin + MINUTES_PER_DAY <= endMin) {
                rawMin + MINUTES_PER_DAY
            } else {
                rawMin
            }
            if (adjusted in startMin..endMin) adjusted to t.toRule else null
        }.sortedBy { it.first }

        var cursor = startMin
        var currentRule = initialRule
        var vfrMin = 0
        var ifrMin = 0

        for ((tMin, nextRule) in normalizedTransitions) {
            if (tMin > cursor) {
                val seg = tMin - cursor
                if (currentRule == FlightRule.VFR) vfrMin += seg else ifrMin += seg
                cursor = tMin
            }
            currentRule = nextRule
        }

        if (endMin > cursor) {
            val seg = endMin - cursor
            if (currentRule == FlightRule.VFR) vfrMin += seg else ifrMin += seg
        }

        return vfrMin to ifrMin
    }

    fun calculateHaversineNm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2.0).pow(2.0) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2.0).pow(2.0)
        val c = 2.0 * asin(min(1.0, sqrt(a)))
        return round2(EARTH_RADIUS_NM * c)
    }

    /**
     * Calculates remaining hours until next maintenance progressively for each line on a logbook page.
     * Note: [allPageLineTotalsDecimal] must include ALL filled lines on the page (even from other CANACs)
     * in chronological order so aircraft airframe total is accurate.
     */
    fun calculateProgressiveMaintenanceHours(
        previousAirframeHours: Double?,
        nextMaintenanceAtHours: Double?,
        allPageLineTotalsDecimal: List<Double?>
    ): List<Double?> {
        if (previousAirframeHours == null || nextMaintenanceAtHours == null) {
            return allPageLineTotalsDecimal.map { null }
        }
        var runningAirframe = previousAirframeHours
        return allPageLineTotalsDecimal.map { lineTotal ->
            if (lineTotal == null) {
                null
            } else {
                runningAirframe += lineTotal
                round1(nextMaintenanceAtHours - runningAirframe)
            }
        }
    }
}
