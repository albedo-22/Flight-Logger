package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.CalculationBase
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LogbookValidationEngineTest {

    @Test
    fun civValidationRequiresExactMinuteMatchForClockTimesAndAllows3MinDecimalTolerance() {
        val civFlight = FlightRecord(
            id = 10L,
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            date = "2026-11-30",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SITA",
            destinationIcao = "SI9J",
            dayDuration = DurationValue(38, null, DurationOriginFormat.HHMM),
            nightDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
            vfrDuration = DurationValue(38, null, DurationOriginFormat.HHMM),
            ifrRealDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
            ifrHoodDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(38, null, DurationOriginFormat.HHMM),
            navigationDuration = DurationValue(26, null, DurationOriginFormat.HHMM),
            roleName = "Piloto em Comando",
            landings = 1
        )

        // Exact clock match (16:47->17:25 = 00:38, 16:57->17:23 = 00:26) + decimal 0.6 (36m, within +/-3m of 38m)
        val matchingPatch = LogbookEnrichmentPatch(
            engineStartUtc = "16:47",
            takeoffUtc = "16:57",
            landingUtc = "17:23",
            engineCutoffUtc = "17:25"
        )
        val matchingTotals = ExtractedWrittenTotals(
            diurno = FlightTimeCalculator.parseDurationText("0.6"),
            vfr = FlightTimeCalculator.parseDurationText("0.6"),
            total = FlightTimeCalculator.parseDurationText("0.6")
        )
        assertTrue(LogbookValidationEngine.validateAgainstCiv(civFlight, matchingPatch, matchingTotals).isEmpty())

        // 1-minute mismatch on engine cutoff (17:26 -> 00:39 vs CIV 00:38) & takeoff (16:56 -> 00:27 vs CIV 00:26) -> critical!
        val clockMismatchWarnings = LogbookValidationEngine.validateAgainstCiv(
            civFlight = civFlight,
            patch = matchingPatch.copy(engineCutoffUtc = "17:26", takeoffUtc = "16:56"),
            writtenTotals = matchingTotals
        )
        assertEquals(2, clockMismatchWarnings.size)
        assertTrue(clockMismatchWarnings.all { it.isCritical })

        // HH:MM written total 00:36 vs CIV 00:38 -> exact check fails (0 min tolerance)
        val hhmmMismatchWarnings = LogbookValidationEngine.validateAgainstCiv(
            civFlight = civFlight,
            patch = matchingPatch,
            writtenTotals = ExtractedWrittenTotals(
                total = FlightTimeCalculator.parseDurationText("00:36")
            )
        )
        assertEquals(1, hhmmMismatchWarnings.size)
        assertTrue(hhmmMismatchWarnings.single().message.contains("TOTAL"))

        // Decimal written total 0.8 (48m) vs CIV 00:38 (+10m > 3m tolerance) -> warning!
        val decimalMismatchWarnings = LogbookValidationEngine.validateAgainstCiv(
            civFlight = civFlight,
            patch = matchingPatch,
            writtenTotals = ExtractedWrittenTotals(
                total = FlightTimeCalculator.parseDurationText("0.8")
            )
        )
        assertEquals(1, decimalMismatchWarnings.size)
        assertTrue(decimalMismatchWarnings.single().message.contains("tolerância ±3 min"))
    }

    @Test
    fun newFlightValidationChecksClockOrderTotalsDayNightVfrIfrAndDeceaWithDecimalTolerance() {
        fun baseRecord(
            start: String = "16:47",
            takeoff: String = "16:57",
            landing: String = "17:23",
            cutoff: String = "17:25",
            total: String = "0.6",
            day: String = "0.6",
            night: String? = null,
            vfr: String = "0.6",
            ifrReal: String? = null
        ) = FlightRecord(
            source = FlightSource.LOGBOOK_PHOTO,
            isCivRegistered = false,
            date = "2026-11-30",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SITA",
            destinationIcao = "SI9J",
            engineStartUtc = start,
            takeoffUtc = takeoff,
            landingUtc = landing,
            engineCutoffUtc = cutoff,
            dayDuration = FlightTimeCalculator.parseDurationText(day) ?: DurationValue(),
            nightDuration = FlightTimeCalculator.parseDurationText(night) ?: DurationValue(),
            vfrDuration = FlightTimeCalculator.parseDurationText(vfr) ?: DurationValue(),
            ifrRealDuration = FlightTimeCalculator.parseDurationText(ifrReal) ?: DurationValue(),
            totalDuration = FlightTimeCalculator.parseDurationText(total) ?: DurationValue(),
            roleName = "Piloto em Comando"
        )

        // Consistent decimal logbook vs DECEA daylight
        assertTrue(
            LogbookValidationEngine.validateNewFlight(
                record = baseRecord(),
                calculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
                deceaOriginSunriseUtc = "08:30",
                deceaDestSunsetUtc = "21:10"
            ).isEmpty()
        )

        // Out-of-order clock times (takeoff 17:57 > landing 17:23)
        val seqWarnings = LogbookValidationEngine.validateNewFlight(
            record = baseRecord(takeoff = "17:57"),
            calculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
            deceaOriginSunriseUtc = "08:30",
            deceaDestSunsetUtc = "21:10"
        )
        assertTrue(seqWarnings.any { it.field == "Sequência" && it.isCritical })

        // Divergent decimal totals + crossing DECEA sunset (sunset 17:07Z -> 20m day, 18m night)
        val divWarnings = LogbookValidationEngine.validateNewFlight(
            record = baseRecord(total = "0.8", day = "0.6", vfr = "0.9"),
            calculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
            deceaOriginSunriseUtc = "08:30",
            deceaDestSunsetUtc = "17:07"
        )
        assertTrue(divWarnings.any { it.field == "TOTAL" && it.isCritical })
        assertTrue(divWarnings.any { it.field == "VFR/IFR" })
        assertTrue(divWarnings.any { it.field == "Diurno (DECEA)" })
        assertTrue(divWarnings.any { it.field == "Noturno (DECEA)" })

        // Exact HH:MM mismatch (00:37 vs 00:38 -> 0 tolerance)
        val exactWarnings = LogbookValidationEngine.validateNewFlight(
            record = baseRecord(total = "00:37", day = "00:38", vfr = "00:38"),
            calculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
            deceaOriginSunriseUtc = "08:30",
            deceaDestSunsetUtc = "21:10"
        )
        assertEquals(1, exactWarnings.size)
        assertEquals("TOTAL", exactWarnings.single().field)
    }

    @Test
    fun newFlightValidationDetectsLogbookDecimalDivergenceEvenWhenMinutesHoldExactClockTime() {
        val matchingRecord = FlightRecord(
            source = FlightSource.LOGBOOK_PHOTO,
            isCivRegistered = false,
            date = "2026-11-30",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SITA",
            destinationIcao = "SI9J",
            engineStartUtc = "16:47",
            takeoffUtc = "16:57",
            landingUtc = "17:23",
            engineCutoffUtc = "17:25",
            dayDuration = DurationValue(38, 0.6, DurationOriginFormat.DECIMAL),
            nightDuration = DurationValue(0, 0.0, DurationOriginFormat.CALCULATED),
            vfrDuration = DurationValue(38, 0.6, DurationOriginFormat.DECIMAL),
            ifrRealDuration = DurationValue(0, 0.0, DurationOriginFormat.CALCULATED),
            totalDuration = DurationValue(38, 0.6, DurationOriginFormat.DECIMAL),
            roleName = "Piloto em Comando"
        )
        assertTrue(
            LogbookValidationEngine.validateNewFlight(
                record = matchingRecord,
                calculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
                deceaOriginSunriseUtc = "08:30",
                deceaDestSunsetUtc = "21:10"
            ).isEmpty()
        )

        val divergentRecord = matchingRecord.copy(
            totalDuration = DurationValue(38, 0.8, DurationOriginFormat.DECIMAL)
        )
        val warnings = LogbookValidationEngine.validateNewFlight(
            record = divergentRecord,
            calculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
            deceaOriginSunriseUtc = "08:30",
            deceaDestSunsetUtc = "21:10"
        )
        assertTrue(warnings.any { it.field == "TOTAL" && it.isCritical })
    }
}
