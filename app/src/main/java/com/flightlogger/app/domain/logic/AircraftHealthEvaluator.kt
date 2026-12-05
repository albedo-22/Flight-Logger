package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.AircraftAlertItem
import com.flightlogger.app.domain.model.AircraftHealthStatus
import com.flightlogger.app.domain.model.AlertSeverity
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.VorCheckRecord
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.Locale

object AircraftHealthEvaluator {

    const val VOR_VALIDITY_DAYS = 30L
    private val FUEL_NUMBER_REGEX = Regex("""(\d+(?:[.,]\d+)?)""")

    fun parseFuelLiters(raw: String?): Double? {
        val clean = raw?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val lower = clean.lowercase(Locale.ROOT)
        if (lower.contains("lb") || lower.contains("kg")) return null

        val match = FUEL_NUMBER_REGEX.find(clean) ?: return null
        val value = match.groupValues[1].replace(",", ".").toDoubleOrNull() ?: return null
        if (value <= 0.0) return null

        return if (lower.contains("gal") || lower.contains("usg")) {
            value * 3.78541
        } else {
            value
        }
    }

    data class FuelBurnResult(
        val averageLph: Double?,
        val blockCount: Int,
        val measuredLegsCount: Int
    )

    private data class BlockAccum(
        var burnedLiters: Double = 0.0,
        var hours: Double = 0.0,
        var legCount: Int = 0
    )

    private fun parseLogbookPageNumber(raw: String?): Int? =
        raw?.filter { it.isDigit() }?.toIntOrNull()

    fun calculateAverageFuelBurnLph(
        regFlights: List<FlightRecord>,
        windowDays: Int,
        today: LocalDate = LocalDate.now()
    ): FuelBurnResult {
        val safeDays = windowDays.coerceIn(1, 3650)
        val cutoffDate = today.minusDays(safeDays.toLong())
        val chronological = regFlights
            .filter { !it.isSimulatorOnly() }
            .sortedWith(
                compareBy<FlightRecord> { it.date }
                    .thenBy { FlightTimeCalculator.normalizeClockHhmm(it.engineStartUtc) ?: "99:99" }
                    .thenBy { parseLogbookPageNumber(it.logbookPageNumber) ?: Int.MAX_VALUE }
                    .thenBy { it.logbookLineNumber ?: Int.MAX_VALUE }
                    .thenBy { it.id }
            )
        val fuelByIndex = chronological.map { parseFuelLiters(it.fuelTotal) }

        val blocks = mutableListOf<BlockAccum>()
        var currentBlock: BlockAccum? = null

        fun closeCurrentBlock() {
            currentBlock?.takeIf { it.legCount > 0 }?.let { blocks.add(it) }
            currentBlock = null
        }

        for (i in 0 until chronological.lastIndex) {
            val curr = chronological[i]
            val currDate = runCatching { LocalDate.parse(curr.date.trim()) }.getOrNull()
            if (currDate == null || currDate.isBefore(cutoffDate)) {
                closeCurrentBlock()
                continue
            }
            val currFuel = fuelByIndex[i]
            val nextFuel = fuelByIndex[i + 1]
            if (currFuel == null || nextFuel == null) {
                closeCurrentBlock()
                continue
            }
            val burnedLiters = currFuel - nextFuel
            if (burnedLiters <= 0.0) {
                closeCurrentBlock()
                continue
            }
            val hours = curr.effectiveTotalMinutes() / 60.0
            if (hours <= 0.0) {
                closeCurrentBlock()
                continue
            }
            val block = currentBlock ?: BlockAccum().also { currentBlock = it }
            block.burnedLiters += burnedLiters
            block.hours += hours
            block.legCount += 1
        }
        closeCurrentBlock()

        if (blocks.isEmpty()) return FuelBurnResult(null, 0, 0)

        val totalBurned = blocks.sumOf { it.burnedLiters }
        val totalHours = blocks.sumOf { it.hours }
        val measuredLegs = blocks.sumOf { it.legCount }
        if (totalHours <= 0.0) return FuelBurnResult(null, 0, 0)

        val avgLph = FlightTimeCalculator.round1(totalBurned / totalHours)
        return FuelBurnResult(avgLph, blocks.size, measuredLegs)
    }

    fun computeVorExpirationDate(checkDateIso: String): String {
        val parsed = runCatching { LocalDate.parse(checkDateIso.trim()) }.getOrElse { LocalDate.now() }
        return parsed.plusDays(VOR_VALIDITY_DAYS).toString()
    }

    fun evaluate(
        flights: List<FlightRecord>,
        vorChecks: List<VorCheckRecord>,
        settings: AppSettings,
        today: LocalDate = LocalDate.now()
    ): List<AircraftHealthStatus> {
        val flightsByReg = flights
            .filter { it.aircraftRegistrationNormalized.isNotBlank() }
            .groupBy { it.aircraftRegistrationNormalized }

        val vorByReg = vorChecks
            .filter { it.aircraftRegistrationNormalized.isNotBlank() }
            .groupBy { it.aircraftRegistrationNormalized }

        val regsWithFuel = flightsByReg
            .filterValues { list -> list.any { parseFuelLiters(it.fuelTotal) != null } }
            .keys

        val monitoredRegs = (
            vorByReg.keys +
                flightsByReg.filterValues { list ->
                    list.any { it.maintenanceRemainingHours != null }
                }.keys +
                regsWithFuel
            ).distinct()

        return monitoredRegs.map { regNorm ->
            val regFlights = flightsByReg[regNorm].orEmpty()
            val sortedFlights = regFlights.sortedWith(
                compareByDescending<FlightRecord> { it.date }
                    .thenByDescending { FlightTimeCalculator.normalizeClockHhmm(it.engineStartUtc) ?: "" }
                    .thenByDescending { parseLogbookPageNumber(it.logbookPageNumber) ?: 0 }
                    .thenByDescending { it.logbookLineNumber ?: 0 }
                    .thenByDescending { it.id }
            )

            val latestVor = vorByReg[regNorm]
                ?.sortedWith(compareByDescending<VorCheckRecord> { it.checkDate }.thenByDescending { it.id })
                ?.firstOrNull()

            val displayReg = sortedFlights.firstOrNull { it.aircraftRegistration.isNotBlank() }?.aircraftRegistration
                ?: latestVor?.aircraftRegistration
                ?: regNorm
            val displayModel = sortedFlights.firstOrNull { it.aircraftModel.isNotBlank() }?.aircraftModel

            val vorDaysRemaining = latestVor?.let { vor ->
                runCatching {
                    ChronoUnit.DAYS.between(today, LocalDate.parse(vor.expirationDate))
                }.getOrNull()
            }

            val vorSeverity = latestVor?.let { vor ->
                when {
                    !vor.isApprovedForIfr || (vorDaysRemaining != null && vorDaysRemaining < 0L) -> AlertSeverity.CRITICAL
                    vorDaysRemaining != null && vorDaysRemaining <= settings.vorAlertDaysBefore -> AlertSeverity.WARNING
                    else -> AlertSeverity.OK
                }
            }

            val latestMaintFlight = sortedFlights.firstOrNull { it.maintenanceRemainingHours != null }
            val maintRemaining = latestMaintFlight?.maintenanceRemainingHours
            val maintType = latestMaintFlight?.maintenanceNextType
            val maintSeverity = maintRemaining?.let { rem ->
                when {
                    rem <= 0.0 -> AlertSeverity.CRITICAL
                    rem <= settings.maintenanceAlertHoursThreshold -> AlertSeverity.WARNING
                    else -> AlertSeverity.OK
                }
            }

            val latestAirframeFlight = sortedFlights.firstOrNull {
                it.maintenanceNextAtHours != null && it.maintenanceRemainingHours != null
            }
            val airframeTotalHours = latestAirframeFlight?.let { f ->
                FlightTimeCalculator.round1(f.maintenanceNextAtHours!! - f.maintenanceRemainingHours!!)
            }
            val safeFuelDays = settings.fuelAvgWindowDays.coerceIn(1, 3650)
            val fuelResult = calculateAverageFuelBurnLph(
                regFlights = regFlights,
                windowDays = safeFuelDays,
                today = today
            )
            val hasFuelRecords = regNorm in regsWithFuel

            AircraftHealthStatus(
                registration = displayReg,
                registrationNormalized = regNorm,
                model = displayModel,
                isMuted = settings.mutedAircraftRegistrations.contains(regNorm),
                latestVorCheck = latestVor,
                vorDaysRemaining = vorDaysRemaining,
                vorSeverity = vorSeverity,
                maintenanceNextType = maintType,
                maintenanceRemainingHours = maintRemaining,
                maintenanceSeverity = maintSeverity,
                airframeTotalHours = airframeTotalHours,
                averageFuelBurnLph = fuelResult.averageLph,
                fuelBlockCount = fuelResult.blockCount,
                fuelMeasuredLegsCount = fuelResult.measuredLegsCount,
                fuelWindowDays = safeFuelDays,
                hasFuelRecords = hasFuelRecords
            )
        }.sortedWith(
            compareBy<AircraftHealthStatus> { it.isMuted }
                .thenByDescending { severityRank(it.vorSeverity) + severityRank(it.maintenanceSeverity) }
                .thenBy { it.registration }
        )
    }

    fun buildAlertItems(statuses: List<AircraftHealthStatus>): List<AircraftAlertItem> {
        val alerts = mutableListOf<AircraftAlertItem>()
        for (status in statuses) {
            if (status.isMuted) continue

            val vor = status.latestVorCheck
            val vorSev = status.vorSeverity
            if (vor != null && (vorSev == AlertSeverity.WARNING || vorSev == AlertSeverity.CRITICAL)) {
                val days = status.vorDaysRemaining
                val msg = when {
                    !vor.isApprovedForIfr ->
                        "${status.registration}: Check VOR (${FlightTimeCalculator.formatIsoDateBr(vor.checkDate)}) REPROVADO para IFR."
                    days != null && days < 0L ->
                        "${status.registration}: Check VOR vencido há ${-days} dia(s) (venceu em ${FlightTimeCalculator.formatIsoDateBr(vor.expirationDate)})."
                    days == 0L ->
                        "${status.registration}: Check VOR vence HOJE (${FlightTimeCalculator.formatIsoDateBr(vor.expirationDate)})."
                    else ->
                        "${status.registration}: Check VOR vence em $days dia(s) (${FlightTimeCalculator.formatIsoDateBr(vor.expirationDate)})."
                }
                alerts.add(
                    AircraftAlertItem(
                        registration = status.registration,
                        isVor = true,
                        severity = vorSev,
                        message = msg
                    )
                )
            }

            val rem = status.maintenanceRemainingHours
            val maintSev = status.maintenanceSeverity
            if (rem != null && (maintSev == AlertSeverity.WARNING || maintSev == AlertSeverity.CRITICAL)) {
                val typeLabel = status.maintenanceNextType?.takeIf { it.isNotBlank() } ?: "Manutenção"
                val msg = if (rem <= 0.0) {
                    String.format(Locale.US, "%s: %s VENCIDA (saldo %.1f h).", status.registration, typeLabel, rem)
                } else {
                    String.format(Locale.US, "%s: restam %.1f h até %s.", status.registration, rem, typeLabel)
                }
                alerts.add(
                    AircraftAlertItem(
                        registration = status.registration,
                        isVor = false,
                        severity = maintSev,
                        message = msg
                    )
                )
            }
        }
        return alerts
    }

    private fun severityRank(sev: AlertSeverity?): Int = when (sev) {
        AlertSeverity.CRITICAL -> 2
        AlertSeverity.WARNING -> 1
        else -> 0
    }
}
