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

    @Test
    fun geminiAlertInfersOnlyPrimaryConflictingFieldAndRespectsExplicitKeys() {
        val screenshotAlert =
            "Horário de corte grafado como 26:33 (horário inválido; provável erro de preenchimento/caligrafia para 16:33 considerando pouso às 16:31 e total de 1.0)"
        assertEquals(
            setOf(ReviewField.ENGINE_CUTOFF_UTC),
            LogbookValidationEngine.inferAffectedFieldsFromGeminiAlert(screenshotAlert)
        )

        assertEquals(
            setOf(ReviewField.TAKEOFF_UTC, ReviewField.TOTAL_DURATION),
            LogbookValidationEngine.inferAffectedFieldsFromGeminiAlert(
                note = screenshotAlert,
                explicitKeys = listOf("decolagemUtc", "total")
            )
        )

        val civFlight = FlightRecord(
            id = 20L,
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            date = "2026-11-19",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SI9J",
            destinationIcao = "SITA",
            dayDuration = DurationValue(59, null, DurationOriginFormat.HHMM),
            vfrDuration = DurationValue(59, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(59, null, DurationOriginFormat.HHMM),
            navigationDuration = DurationValue(51, null, DurationOriginFormat.HHMM),
            roleName = "Piloto em Comando"
        )
        val civPatch = LogbookEnrichmentPatch(
            engineStartUtc = "15:34",
            takeoffUtc = "15:40",
            landingUtc = "16:31",
            engineCutoffUtc = "16:33"
        )
        val civWarnings = LogbookValidationEngine.validateAgainstCiv(
            civFlight = civFlight,
            patch = civPatch,
            writtenTotals = ExtractedWrittenTotals(
                geminiAlertNote = screenshotAlert,
                geminiAlertFields = LogbookValidationEngine.inferAffectedFieldsFromGeminiAlert(
                    note = screenshotAlert,
                    explicitKeys = listOf("corteUtc")
                )
            )
        )
        assertEquals(1, civWarnings.size)
        assertEquals(setOf(ReviewField.ENGINE_CUTOFF_UTC), civWarnings.single().affectedFields)

        // Also check clock mismatch + DECEA warnings populate affectedFields
        val mismatchPatch = civPatch.copy(takeoffUtc = "15:39", engineCutoffUtc = "16:34")
        val mismatchWarnings = LogbookValidationEngine.validateAgainstCiv(civFlight, mismatchPatch, null)
        assertTrue(mismatchWarnings.any {
            it.field == "Acion. → Corte" &&
                it.affectedFields == setOf(ReviewField.ENGINE_START_UTC, ReviewField.ENGINE_CUTOFF_UTC)
        })
        assertTrue(mismatchWarnings.any {
            it.field == "Decol. → Pouso" &&
                it.affectedFields == setOf(ReviewField.TAKEOFF_UTC, ReviewField.LANDING_UTC)
        })

        val newFlightWarnings = LogbookValidationEngine.validateNewFlight(
            record = FlightRecord(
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
                vfrDuration = DurationValue(38, 0.6, DurationOriginFormat.DECIMAL),
                totalDuration = DurationValue(38, 0.8, DurationOriginFormat.DECIMAL),
                roleName = "Piloto em Comando"
            ),
            calculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
            deceaOriginSunriseUtc = "08:30",
            deceaDestSunsetUtc = "17:07",
            geminiAlertNote = "Dígito do corte ambíguo"
        )
        assertTrue(newFlightWarnings.any {
            it.field == "Leitura OCR" && it.affectedFields == setOf(ReviewField.ENGINE_CUTOFF_UTC)
        })
        assertTrue(newFlightWarnings.any {
            it.field == "TOTAL" && it.affectedFields == setOf(ReviewField.TOTAL_DURATION)
        })
        assertTrue(newFlightWarnings.any {
            it.field == "Diurno (DECEA)" && it.affectedFields == setOf(ReviewField.DAY_DURATION)
        })
        assertTrue(newFlightWarnings.any {
            it.field == "Noturno (DECEA)" && it.affectedFields == setOf(ReviewField.NIGHT_DURATION)
        })
    }
}
