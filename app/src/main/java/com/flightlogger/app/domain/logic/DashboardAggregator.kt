package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.DashboardBreakdownItem
import com.flightlogger.app.domain.model.DashboardFilter
import com.flightlogger.app.domain.model.DashboardSummary
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.IfrFilterType
import com.flightlogger.app.domain.model.PeriodFilterType
import com.flightlogger.app.domain.model.RegistrationOption
import java.util.Locale

object DashboardAggregator {

    private class MutableBreakdownAccum(var minutes: Int = 0, var count: Int = 0)

    fun aggregate(flights: List<FlightRecord>, filter: DashboardFilter): DashboardSummary {
        // Strictly include only the user's own flights (never other-CANAC flights)
        // and exclude non-counted ground instructor supervision (V2 - Instrutor de Voo em Solo),
        // matching ANAC SACI / IS 61-001 flight-hour totals.
        val userFlights = flights.filter { it.isUserFlight() && !it.isNonCountedGroundInstructor() }

        // Defensive guard: enforce mutual exclusivity between Period (Day/Night) and IFR (Real/Hood)
        val effectiveIfrFilter = if (filter.periodFilter.isNotEmpty()) emptySet() else filter.ifrFilter

        val availableRoles = userFlights
            .map { it.roleName.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

        val availableModels = userFlights
            .map { it.aircraftModel.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .sorted()

        val availableRegistrations = userFlights
            .filter { it.aircraftRegistration.isNotBlank() }
            .groupBy { DuplicateDetector.normalizeRegistration(it.aircraftRegistration) }
            .filterKeys { it.isNotEmpty() }
            .map { (norm, list) ->
                val bestDisplay = list
                    .map { it.aircraftRegistration.trim().uppercase(Locale.US) }
                    .firstOrNull { it.contains("-") }
                    ?: list.first().aircraftRegistration.trim().uppercase(Locale.US)
                RegistrationOption(normalized = norm, display = bestDisplay)
            }
            .sortedBy { it.display }

        val roleAndModelMatched = userFlights.filter { flight ->
            val roleOk = filter.selectedRoles.isEmpty() || filter.selectedRoles.contains(flight.roleName.trim())
            val modelOk = filter.selectedModels.isEmpty() || filter.selectedModels.contains(flight.aircraftModel.trim())
            val regOk = filter.selectedRegistrationNormalized.isNullOrBlank() ||
                DuplicateDetector.normalizeRegistration(flight.aircraftRegistration) == filter.selectedRegistrationNormalized
            roleOk && modelOk && regOk
        }

        var totalMinutes = 0
        var totalSimulatorMinutes = 0
        var flightCount = 0
        var totalLandings = 0
        var totalMiles = 0.0

        val modelMinutesMap = linkedMapOf<String, MutableBreakdownAccum>()
        val roleMinutesMap = linkedMapOf<String, MutableBreakdownAccum>()

        for (flight in roleAndModelMatched) {
            if (filter.periodFilter.isEmpty() && effectiveIfrFilter.isEmpty()) {
                totalSimulatorMinutes += flight.simulatorDuration.minutes ?: 0
            }

            if (flight.isSimulatorOnly()) {
                continue
            }

            val contributedMinutes = contributedMinutesFor(flight, filter.periodFilter, effectiveIfrFilter)
            val includeFlight = when {
                filter.periodFilter.isEmpty() && effectiveIfrFilter.isEmpty() -> true
                else -> contributedMinutes > 0
            }

            if (includeFlight) {
                totalMinutes += contributedMinutes
                flightCount++
                totalLandings += flight.landings
                totalMiles += (flight.navigationMiles ?: 0.0)

                val modelKey = flight.aircraftModel.ifBlank { "Outros" }
                modelMinutesMap.getOrPut(modelKey) { MutableBreakdownAccum() }.apply {
                    minutes += contributedMinutes
                    count++
                }

                val roleKey = flight.roleName.ifBlank { "Outros" }
                roleMinutesMap.getOrPut(roleKey) { MutableBreakdownAccum() }.apply {
                    minutes += contributedMinutes
                    count++
                }
            }
        }

        val byModel = modelMinutesMap.entries
            .map { DashboardBreakdownItem(it.key, it.value.minutes, it.value.count) }
            .sortedByDescending { it.minutes }

        val byRole = roleMinutesMap.entries
            .map { DashboardBreakdownItem(it.key, it.value.minutes, it.value.count) }
            .sortedByDescending { it.minutes }

        return DashboardSummary(
            totalMinutes = totalMinutes,
            totalSimulatorMinutes = totalSimulatorMinutes,
            flightCount = flightCount,
            totalLandings = totalLandings,
            totalNavigationMiles = FlightTimeCalculator.round2(totalMiles),
            byModel = byModel,
            byRole = byRole,
            availableRoles = availableRoles,
            availableModels = availableModels,
            availableRegistrations = availableRegistrations
        )
    }

    private fun contributedMinutesFor(
        flight: FlightRecord,
        periodFilter: Set<PeriodFilterType>,
        ifrFilter: Set<IfrFilterType>
    ): Int {
        if (periodFilter.isNotEmpty()) {
            var sum = 0
            if (periodFilter.contains(PeriodFilterType.DAY)) {
                sum += flight.dayDuration.minutes ?: 0
            }
            if (periodFilter.contains(PeriodFilterType.NIGHT)) {
                sum += flight.nightDuration.minutes ?: 0
            }
            return sum
        }

        if (ifrFilter.isNotEmpty()) {
            var sum = 0
            if (ifrFilter.contains(IfrFilterType.IFR_REAL)) {
                sum += flight.ifrRealDuration.minutes ?: 0
            }
            if (ifrFilter.contains(IfrFilterType.IFR_HOOD)) {
                sum += flight.ifrHoodDuration.minutes ?: 0
            }
            return sum
        }

        return flight.effectiveTotalMinutes()
    }
}
