package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.AlertSeverity
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.DashboardFilter
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.VorCheckRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class AircraftHealthEvaluatorTest {

    private fun flightWithMaint(
        id: Long,
        date: String,
        reg: String,
        remaining: Double
    ): FlightRecord = FlightRecord(
        id = id,
        source = FlightSource.LOGBOOK_PHOTO,
        isCivRegistered = false,
        date = date,
        aircraftRegistration = reg,
        aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(reg),
        aircraftModel = "SR22",
        originIcao = "SBBH",
        destinationIcao = "SICK",
        roleName = "Piloto em Comando",
        maintenanceNextType = "100H",
        maintenanceRemainingHours = remaining
    )

    @Test
    fun vorExpirationAndSeveritiesFollow30DaysRbac91171() {
        val checkDate = "2026-12-02"
        val expDate = AircraftHealthEvaluator.computeVorExpirationDate(checkDate)
        assertEquals("2027-01-01", expDate)

        val vorOk = VorCheckRecord(
            id = 1L,
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            checkDate = checkDate,
            expirationDate = expDate,
            isApprovedForIfr = true
        )
        val settings = AppSettings(vorAlertDaysBefore = 5, maintenanceAlertHoursThreshold = 10.0)

        // 10 days before expiration -> OK
        val statusOk = AircraftHealthEvaluator.evaluate(
            flights = emptyList(),
            vorChecks = listOf(vorOk),
            settings = settings,
            today = LocalDate.of(2026, 12, 22)
        ).single()
        assertEquals(AlertSeverity.OK, statusOk.vorSeverity)
        assertEquals(10L, statusOk.vorDaysRemaining)
        assertTrue(AircraftHealthEvaluator.buildAlertItems(listOf(statusOk)).isEmpty())

        // 4 days before expiration -> WARNING + alert generated
        val statusWarn = AircraftHealthEvaluator.evaluate(
            flights = emptyList(),
            vorChecks = listOf(vorOk),
            settings = settings,
            today = LocalDate.of(2026, 12, 28)
        ).single()
        assertEquals(AlertSeverity.WARNING, statusWarn.vorSeverity)
        assertEquals(4L, statusWarn.vorDaysRemaining)
        assertEquals(1, AircraftHealthEvaluator.buildAlertItems(listOf(statusWarn)).size)

        // Expired or NOT approved for IFR -> CRITICAL
        val statusExpired = AircraftHealthEvaluator.evaluate(
            flights = emptyList(),
            vorChecks = listOf(vorOk),
            settings = settings,
            today = LocalDate.of(2027, 1, 2)
        ).single()
        assertEquals(AlertSeverity.CRITICAL, statusExpired.vorSeverity)

        val statusFailedIfr = AircraftHealthEvaluator.evaluate(
            flights = emptyList(),
            vorChecks = listOf(vorOk.copy(isApprovedForIfr = false)),
            settings = settings,
            today = LocalDate.of(2026, 12, 5)
        ).single()
        assertEquals(AlertSeverity.CRITICAL, statusFailedIfr.vorSeverity)
    }

    @Test
    fun maintenanceUsesLatestFlightAndRespectsThresholds() {
        val settings = AppSettings(vorAlertDaysBefore = 5, maintenanceAlertHoursThreshold = 10.0)
        val flights = listOf(
            flightWithMaint(id = 1L, date = "2026-11-30", reg = "PR-AIM", remaining = 15.0),
            flightWithMaint(id = 2L, date = "2026-12-03", reg = "PR-AIM", remaining = 5.9),
            flightWithMaint(id = 3L, date = "2026-12-01", reg = "PR-VPM", remaining = 0.0),
            flightWithMaint(id = 4L, date = "2026-12-01", reg = "PT-VHW", remaining = 22.4)
        )

        val statuses = AircraftHealthEvaluator.evaluate(flights, emptyList(), settings)
        val byReg = statuses.associateBy { it.registrationNormalized }

        assertEquals(5.9, byReg["PRAIM"]?.maintenanceRemainingHours ?: 0.0, 0.001)
        assertEquals(AlertSeverity.WARNING, byReg["PRAIM"]?.maintenanceSeverity)
        assertEquals(AlertSeverity.CRITICAL, byReg["PRVPM"]?.maintenanceSeverity)
        assertEquals(AlertSeverity.OK, byReg["PTVHW"]?.maintenanceSeverity)

        val alerts = AircraftHealthEvaluator.buildAlertItems(statuses)
        assertEquals(2, alerts.size)
    }

    @Test
    fun mutedAircraftGeneratesNoNotifications() {
        val vor = VorCheckRecord(
            id = 1L,
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            checkDate = "2026-12-02",
            expirationDate = "2027-01-01",
            isApprovedForIfr = false
        )
        val flight = flightWithMaint(id = 1L, date = "2026-12-03", reg = "PR-AIM", remaining = 2.0)
        val settings = AppSettings(mutedAircraftRegistrations = setOf("PRAIM"))

        val statuses = AircraftHealthEvaluator.evaluate(listOf(flight), listOf(vor), settings)
        assertTrue(statuses.single().isMuted)
        assertTrue(AircraftHealthEvaluator.buildAlertItems(statuses).isEmpty())
    }

    @Test
    fun airframeTotalHoursAndUserHoursIncludeOtherCanacForAircraftOnly() {
        val userCiv = FlightRecord(
            id = 1L,
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            date = "2026-11-10",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SBBH",
            destinationIcao = "SICK",
            dayDuration = DurationValue(120, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(120, null, DurationOriginFormat.HHMM),
            roleName = "Piloto em Comando",
            landings = 1
        )
        val userPhoto = FlightRecord(
            id = 2L,
            source = FlightSource.LOGBOOK_PHOTO,
            isCivRegistered = false,
            date = "2026-12-01",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SICK",
            destinationIcao = "SBBH",
            engineStartUtc = "12:00",
            totalDuration = DurationValue(90, null, DurationOriginFormat.DECIMAL),
            roleName = "Piloto em Comando",
            pilotCanac = "314238",
            isOtherCanacFlight = false,
            landings = 1,
            maintenanceNextType = "100H",
            maintenanceNextAtHours = 3198.7,
            maintenanceRemainingHours = 6.9
        )
        val otherCanacFlight = FlightRecord(
            id = 3L,
            source = FlightSource.LOGBOOK_PHOTO,
            isCivRegistered = false,
            date = "2026-12-03",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SBBH",
            destinationIcao = "SBJD",
            engineStartUtc = "14:00",
            totalDuration = DurationValue(60, null, DurationOriginFormat.DECIMAL),
            roleName = "Co-Piloto",
            pilotCanac = "999999",
            isOtherCanacFlight = true,
            landings = 2,
            maintenanceNextType = "100H",
            maintenanceNextAtHours = 3198.7,
            maintenanceRemainingHours = 5.9
        )

        val otherRegUserFlight = FlightRecord(
            id = 4L,
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            date = "2026-12-04",
            aircraftRegistration = "PRVPM",
            aircraftRegistrationNormalized = "PRVPM",
            aircraftModel = "C172",
            originIcao = "SBBH",
            destinationIcao = "SICK",
            dayDuration = DurationValue(45, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(45, null, DurationOriginFormat.HHMM),
            roleName = "Piloto em Comando",
            landings = 1
        )
        val userPhotoNormalizedNoDash = userPhoto.copy(aircraftRegistration = "PRAIM")

        val allFlights = listOf(userCiv, userPhotoNormalizedNoDash, otherCanacFlight, otherRegUserFlight)
        val status = AircraftHealthEvaluator.evaluate(allFlights, emptyList(), AppSettings())
            .single { it.registrationNormalized == "PRAIM" }

        assertEquals(3192.8, status.airframeTotalHours ?: 0.0, 0.01)
        assertEquals(5.9, status.maintenanceRemainingHours ?: 0.0, 0.01)

        // All user flights across aircraft (excludes other-CANAC flight id=3)
        val summaryAll = DashboardAggregator.aggregate(allFlights, DashboardFilter())
        assertEquals(255, summaryAll.totalMinutes)
        assertEquals(3, summaryAll.flightCount)
        assertEquals(listOf("PR-AIM", "PRVPM"), summaryAll.availableRegistrations.map { it.display })
        assertEquals(listOf("PRAIM", "PRVPM"), summaryAll.availableRegistrations.map { it.normalized })

        // Filtered by registration PR-AIM (normalized PRAIM) -> excludes other-CANAC & PRVPM
        val summaryPrAim = DashboardAggregator.aggregate(
            allFlights,
            DashboardFilter(selectedRegistrationNormalized = "PRAIM")
        )
        assertEquals(210, summaryPrAim.totalMinutes)
        assertEquals(2, summaryPrAim.flightCount)
        assertEquals(2, summaryPrAim.totalLandings)
        assertEquals(listOf("Piloto em Comando"), summaryPrAim.availableRoles)
    }

    @Test
    fun fuelConsumptionLphComputesBlocksWithinDayWindowAndSkipsRefuelsAndGaps() {
        assertEquals(306.0, AircraftHealthEvaluator.parseFuelLiters("306L") ?: 0.0, 0.01)
        assertEquals(229.5, AircraftHealthEvaluator.parseFuelLiters("229,5 L") ?: 0.0, 0.01)
        assertEquals(378.541, AircraftHealthEvaluator.parseFuelLiters("100 gal") ?: 0.0, 0.01)
        assertNull(AircraftHealthEvaluator.parseFuelLiters("500 lb"))

        fun leg(
            id: Long,
            date: String,
            startUtc: String,
            minutes: Int,
            fuel: String?,
            otherCanac: Boolean = false
        ) = FlightRecord(
            id = id,
            source = FlightSource.LOGBOOK_PHOTO,
            isCivRegistered = false,
            date = date,
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SBBH",
            destinationIcao = "SICK",
            engineStartUtc = startUtc,
            totalDuration = DurationValue(minutes, null, DurationOriginFormat.DECIMAL),
            roleName = "Piloto em Comando",
            isOtherCanacFlight = otherCanac,
            fuelTotal = fuel
        )

        val today = LocalDate.of(2026, 12, 5)
        // Old block (51 days before today -> outside 30-day window, inside 60-day window):
        //   2026-10-15: 300L (60m = 1.0h) -> 240L (60m = 1.0h) => burned 60L / 1.0h (1 block, 1 leg)
        // Within 30-day window:
        //   Block 1 (3 consecutive flights without refueling):
        //     2026-11-28: 306L (36m = 0.6h) -> 276L (60m = 1.0h) -> 220L (72m = 1.2h)
        //     => total burned in block 1 = (306-276) + (276-220) = 86L in 1.6h (2 measured legs)
        //   Refuel between 220L -> 306L
        //   Block 2 (2 consecutive flights without refueling, including another CANAC):
        //     2026-12-02: 306L (84m = 1.4h, other CANAC) -> 229L (66m = 1.1h)
        //     => burned 77L in 1.4h (1 measured leg)
        //   Null gap (229L -> null -> 200L) breaks block cleanly without false pairing
        val flights = listOf(
            leg(1L, "2026-10-15", "09:00", 60, "300L"),
            leg(2L, "2026-10-15", "11:00", 60, "240L"),
            leg(3L, "2026-11-28", "10:00", 36, "306L"),
            leg(4L, "2026-11-28", "12:00", 60, "276L"),
            leg(5L, "2026-11-29", "09:00", 72, "220L"),
            leg(6L, "2026-12-02", "09:00", 84, "306L", otherCanac = true),
            leg(7L, "2026-12-02", "11:00", 66, "229L"),
            leg(8L, "2026-12-03", "14:00", 60, null),
            leg(9L, "2026-12-04", "10:00", 60, "200L")
        )

        // Default 30 days -> Block 1 (86L / 1.6h) + Block 2 (77L / 1.4h) = 163L / 3.0h = 54.3 L/h
        val status30d = AircraftHealthEvaluator.evaluate(
            flights = flights,
            vorChecks = emptyList(),
            settings = AppSettings(fuelAvgWindowDays = 30),
            today = today
        ).single()
        assertEquals(54.3, status30d.averageFuelBurnLph ?: 0.0, 0.01)
        assertEquals(2, status30d.fuelBlockCount)
        assertEquals(3, status30d.fuelMeasuredLegsCount)
        assertEquals(30, status30d.fuelWindowDays)
        assertTrue(status30d.hasFuelRecords)

        // 60 days -> includes Old Block (60L / 1.0h): (60 + 86 + 77) / (1.0 + 1.6 + 1.4) = 223 / 4.0 = 55.8 L/h
        val status60d = AircraftHealthEvaluator.evaluate(
            flights = flights,
            vorChecks = emptyList(),
            settings = AppSettings(fuelAvgWindowDays = 60),
            today = today
        ).single()
        assertEquals(55.8, status60d.averageFuelBurnLph ?: 0.0, 0.01)
        assertEquals(3, status60d.fuelBlockCount)
        assertEquals(4, status60d.fuelMeasuredLegsCount)
    }
}
