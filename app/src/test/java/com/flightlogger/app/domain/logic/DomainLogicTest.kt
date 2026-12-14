package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.CalculationBase
import com.flightlogger.app.domain.model.DashboardFilter
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightRule
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.IfrFilterType
import com.flightlogger.app.domain.model.PeriodFilterType
import com.flightlogger.app.domain.model.RuleTransition
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class DomainLogicTest {

    @Test
    fun roleMapperMapsAllAnacCodesToCivNames() {
        assertEquals("Piloto em Comando", RoleMapper.toCivRoleName("P1"))
        assertEquals("Piloto em Instrução", RoleMapper.toCivRoleName("i1"))
        assertEquals("Piloto em Instrução para Comando", RoleMapper.toCivRoleName("I2"))
        assertEquals("Co-Piloto Single Pilot", RoleMapper.toCivRoleName("O1"))
        assertEquals(
            "Co-Piloto Single Pilot com co-piloto, por questão regulamentar",
            RoleMapper.toCivRoleName("O2")
        )
        assertEquals("Co-Piloto", RoleMapper.toCivRoleName("O3"))
        assertEquals("Instrutor de Voo", RoleMapper.toCivRoleName("V1"))
        assertEquals("Instrutor de Voo em Solo", RoleMapper.toCivRoleName("V2"))
        assertEquals("Instrutor de Voo - Observador", RoleMapper.toCivRoleName("V3"))
        assertEquals("Comissário", RoleMapper.toCivRoleName("C"))
        assertEquals("Mecânico de Voo", RoleMapper.toCivRoleName("M"))
        assertEquals("Tripulante Extra", RoleMapper.toCivRoleName("X"))
        assertEquals("Outro", RoleMapper.toCivRoleName("D"))
    }

    @Test
    fun durationFormattingPreservesOriginalAndTogglesCleanly() {
        // Imported from CIV (HH:MM -> decimal -> HH:MM)
        val civDur = DurationValue(minutes = 67, originalDecimal = null, originFormat = DurationOriginFormat.HHMM)
        assertEquals("01:07", FlightTimeCalculator.formatDurationDisplay(civDur, showDecimal = false))
        assertEquals("1.1", FlightTimeCalculator.formatDurationDisplay(civDur, showDecimal = true))

        // Photo filled in decimal (1.4h -> defaults to HH:MM, toggles to 1.4h)
        val photoDur = FlightTimeCalculator.parseDurationText("1.4")!!
        assertEquals("1.4", FlightTimeCalculator.formatDurationDisplay(photoDur, showDecimal = true))
        assertEquals("01:24", FlightTimeCalculator.formatDurationDisplay(photoDur, showDecimal = false))
    }

    @Test
    fun combineExactWithWrittenAndCalculatedDurationStoreDualValues() {
        val exactTotal = FlightTimeCalculator.calculateTotalMinutes("15:34", "16:33")!!
        assertEquals(59, exactTotal)

        val written = FlightTimeCalculator.parseDurationText("1.0")
        val dual = FlightTimeCalculator.combineExactWithWritten(exactTotal, written)
        assertEquals(59, dual.minutes)
        assertEquals(1.0, dual.originalDecimal ?: -1.0, 0.001)
        assertEquals(DurationOriginFormat.DECIMAL, dual.originFormat)
        assertEquals("00:59", FlightTimeCalculator.formatDurationDisplay(dual, showDecimal = false))
        assertEquals("1.0", FlightTimeCalculator.formatDurationDisplay(dual, showDecimal = true))

        val calc59 = FlightTimeCalculator.calculatedDuration(59)
        assertEquals(59, calc59.minutes)
        assertEquals(1.0, calc59.originalDecimal ?: -1.0, 0.001)
        assertEquals("00:59", FlightTimeCalculator.formatDurationDisplay(calc59, showDecimal = false))
        assertEquals("1.0", FlightTimeCalculator.formatDurationDisplay(calc59, showDecimal = true))

        val calc51 = FlightTimeCalculator.calculatedDuration(51)
        assertEquals(51, calc51.minutes)
        assertEquals(0.8, calc51.originalDecimal ?: -1.0, 0.001)
        assertEquals("00:51", FlightTimeCalculator.formatDurationDisplay(calc51, showDecimal = false))
        assertEquals("0.8", FlightTimeCalculator.formatDurationDisplay(calc51, showDecimal = true))
    }

    @Test
    fun minutesToDecimal1UsesAviationHalfDownTenthsTableAndIgnoresStaleCachedDecimal() {
        // 2:03 (123 min) -> 2.0H; 2:04 (124 min) -> 2.1H
        assertEquals(2.0, FlightTimeCalculator.minutesToDecimal1(123), 0.0001)
        assertEquals(2.1, FlightTimeCalculator.minutesToDecimal1(124), 0.0001)

        // All boundary values across 0..60 minutes
        val expectedBoundaries = listOf(
            0 to 0.0, 3 to 0.0,
            4 to 0.1, 9 to 0.1,
            10 to 0.2, 15 to 0.2,
            16 to 0.3, 21 to 0.3,
            22 to 0.4, 27 to 0.4,
            28 to 0.5, 33 to 0.5,
            34 to 0.6, 39 to 0.6,
            40 to 0.7, 45 to 0.7,
            46 to 0.8, 51 to 0.8,
            52 to 0.9, 57 to 0.9,
            58 to 1.0, 60 to 1.0
        )
        for ((mins, expected) in expectedBoundaries) {
            assertEquals("minutes=$mins", expected, FlightTimeCalculator.minutesToDecimal1(mins), 0.0001)
        }

        // Stale originalDecimal on CALCULATED / HHMM must be ignored in favor of dynamic rounding
        val staleCalculated = DurationValue(123, 2.1, DurationOriginFormat.CALCULATED)
        assertEquals("2.0", FlightTimeCalculator.formatDurationDisplay(staleCalculated, showDecimal = true))

        val staleHhmm = DurationValue(123, 2.1, DurationOriginFormat.HHMM)
        assertEquals("2.0", FlightTimeCalculator.formatDurationDisplay(staleHhmm, showDecimal = true))

        // Explicit DECIMAL written in logbook must still preserve its originalDecimal
        val explicitLogbookDecimal = DurationValue(123, 2.1, DurationOriginFormat.DECIMAL)
        assertEquals("2.1", FlightTimeCalculator.formatDurationDisplay(explicitLogbookDecimal, showDecimal = true))
    }

    @Test
    fun parseDurationInputPreservingDualHandlesHhmmAndDecimalEdits() {
        val logbookDual = DurationValue(minutes = 59, originalDecimal = 1.0, originFormat = DurationOriginFormat.DECIMAL)

        val editedDec = FlightTimeCalculator.parseDurationInputPreservingDual("1.1", logbookDual)!!
        assertEquals(59, editedDec.minutes)
        assertEquals(1.1, editedDec.originalDecimal ?: -1.0, 0.001)
        assertEquals(DurationOriginFormat.DECIMAL, editedDec.originFormat)

        val editedHhmm = FlightTimeCalculator.parseDurationInputPreservingDual("00:55", logbookDual)!!
        assertEquals(55, editedHhmm.minutes)
        assertEquals(1.0, editedHhmm.originalDecimal ?: -1.0, 0.001)
        assertEquals(DurationOriginFormat.DECIMAL, editedHhmm.originFormat)

        val calcDual = FlightTimeCalculator.calculatedDuration(59)
        val editedCalcHhmm = FlightTimeCalculator.parseDurationInputPreservingDual("00:55", calcDual)!!
        assertEquals(55, editedCalcHhmm.minutes)
        assertEquals(0.9, editedCalcHhmm.originalDecimal ?: -1.0, 0.001)
        assertEquals(DurationOriginFormat.HHMM, editedCalcHhmm.originFormat)

        assertNull(FlightTimeCalculator.parseDurationInputPreservingDual("01:", calcDual))
        assertTrue(FlightTimeCalculator.parseDurationInputPreservingDual("", calcDual)!!.isEmpty)
    }

    @Test
    fun calculationBaseSelectsEngineOrTakeoffIntervalForBlankLogbookTotals() {
        val engineInterval = FlightTimeCalculator.selectBaseInterval(
            CalculationBase.ENGINE_START_TO_CUTOFF, "15:34", "15:40", "16:31", "16:33"
        )!!
        val engineMin = FlightTimeCalculator.durationMinutesUtc(engineInterval.first, engineInterval.second)!!
        val engineDur = FlightTimeCalculator.calculatedDuration(engineMin)
        assertEquals(59, engineDur.minutes)
        assertEquals(1.0, engineDur.originalDecimal ?: -1.0, 0.001)

        val takeoffInterval = FlightTimeCalculator.selectBaseInterval(
            CalculationBase.TAKEOFF_TO_LANDING, "15:34", "15:40", "16:31", "16:33"
        )!!
        val takeoffMin = FlightTimeCalculator.durationMinutesUtc(takeoffInterval.first, takeoffInterval.second)!!
        val takeoffDur = FlightTimeCalculator.calculatedDuration(takeoffMin)
        assertEquals(51, takeoffDur.minutes)
        assertEquals(0.8, takeoffDur.originalDecimal ?: -1.0, 0.001)
    }

    @Test
    fun totalAlwaysEngineStartToCutoffAndNavigationAlwaysTakeoffToLanding() {
        val total = FlightTimeCalculator.calculateTotalMinutes("19:29", "20:36")
        assertEquals(67, total)

        val navCross = FlightTimeCalculator.calculateNavigationMinutes("SICK", "SI9J", "19:43", "20:34")
        assertEquals(51, navCross)

        val navLocal = FlightTimeCalculator.calculateNavigationMinutes("SITA", "SITA", "10:00", "11:00")
        assertEquals(0, navLocal)
    }

    @Test
    fun dayNightSplitFollowsOriginSunriseAndDestSunsetIncludingUtcMidnight() {
        // Origin sunrise 08:08Z, Dest sunset 21:07Z
        // Flight 20:37Z -> 21:30Z => 30m Day (20:37..21:07), 23m Night (21:07..21:30)
        val split1 = FlightTimeCalculator.calculateDayNightMinutes("20:37", "21:30", "08:08", "21:07")!!
        assertEquals(30 to 23, split1)

        // Flight crossing midnight UTC: 23:30Z -> 01:30Z => 100% Night (120m)
        val split2 = FlightTimeCalculator.calculateDayNightMinutes("23:30", "01:30", "08:08", "21:07")!!
        assertEquals(0 to 120, split2)

        // Takeoff before sunrise: 07:30Z -> 09:00Z => 38m Night (07:30..08:08), 52m Day (08:08..09:00)
        val split3 = FlightTimeCalculator.calculateDayNightMinutes("07:30", "09:00", "08:08", "21:07")!!
        assertEquals(52 to 38, split3)

        // Overnight crossing UTC midnight into sunrise: 23:30Z -> 09:00Z => 52m Day, 518m Night
        val split4 = FlightTimeCalculator.calculateDayNightMinutes("23:30", "09:00", "08:08", "21:07")!!
        assertEquals(52 to 518, split4)
    }

    @Test
    fun vfrIfrTransitionsCalculateCorrectlyWithBothBases() {
        // Engine start 17:52, Takeoff 18:00, Landing 20:03, Cutoff 20:05
        // Transition to IFR at 18:16
        val intervalStartCutoff = FlightTimeCalculator.selectBaseInterval(
            CalculationBase.ENGINE_START_TO_CUTOFF, "17:52", "18:00", "20:03", "20:05"
        )!!
        val res1 = FlightTimeCalculator.calculateVfrIfrMinutes(
            intervalStartCutoff.first,
            intervalStartCutoff.second,
            FlightRule.VFR,
            listOf(RuleTransition("18:16", FlightRule.IFR))
        )!!
        // VFR: 17:52..18:16 = 24m (0.4h); IFR: 18:16..20:05 = 109m (1.8h)
        assertEquals(24 to 109, res1)

        // Multiple transitions: VFR -> IFR at 18:16 -> VFR at 19:16 (60m IFR, remaining VFR)
        val res2 = FlightTimeCalculator.calculateVfrIfrMinutes(
            "17:52",
            "20:05",
            FlightRule.VFR,
            listOf(
                RuleTransition("18:16", FlightRule.IFR),
                RuleTransition("19:16", FlightRule.VFR)
            )
        )!!
        // Total = 133m, IFR = 60m, VFR = 73m
        assertEquals(73 to 60, res2)
    }

    @Test
    fun haversineNauticalMilesMatchesReferenceCoordinates() {
        // SICK (-17.680556, -42.529444) to SI9J (-16.313333, -41.492778)
        val nm = FlightTimeCalculator.calculateHaversineNm(-17.680556, -42.529444, -16.313333, -41.492778)
        assertTrue("Expected ~101.4 NM, got $nm", nm in 99.0..103.5)
    }

    @Test
    fun progressiveMaintenanceCalculatesRemainingHoursAcrossAllPageLines() {
        // From user's logbook photo:
        // Prev airframe: 3187.0, Next Maint (100H): 3198.7
        // Lines: 0.6, 2.2, 1.4, 1.1, 0.5 -> total 5.8 -> remaining 5.9
        val remaining = FlightTimeCalculator.calculateProgressiveMaintenanceHours(
            previousAirframeHours = 3187.0,
            nextMaintenanceAtHours = 3198.7,
            allPageLineTotalsDecimal = listOf(0.6, 2.2, 1.4, 1.1, 0.5)
        )
        assertEquals(listOf(11.1, 8.9, 7.5, 6.4, 5.9), remaining)
    }

    @Test
    fun dashboardEnforcesMutualExclusionAndAggregatesCorrectly() {
        val f1 = FlightRecord(
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            date = "2026-12-03",
            aircraftRegistration = "PRAIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SBBH",
            destinationIcao = "SICK",
            dayDuration = DurationValue(85, null, DurationOriginFormat.HHMM),
            nightDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
            ifrRealDuration = DurationValue(60, null, DurationOriginFormat.HHMM),
            ifrHoodDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(85, null, DurationOriginFormat.HHMM),
            roleName = "Piloto em Comando",
            landings = 1,
            navigationMiles = 153.37
        )
        val f2 = FlightRecord(
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            date = "2026-12-02",
            aircraftRegistration = "PRVPM",
            aircraftRegistrationNormalized = "PRVPM",
            aircraftModel = "152",
            originIcao = "SBMK",
            destinationIcao = "SBMK",
            dayDuration = DurationValue(30, null, DurationOriginFormat.HHMM),
            nightDuration = DurationValue(20, null, DurationOriginFormat.HHMM),
            ifrRealDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
            ifrHoodDuration = DurationValue(30, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(50, null, DurationOriginFormat.HHMM),
            roleName = "Piloto em Instrução",
            landings = 3,
            navigationMiles = 0.0
        )

        val picSr22IfrReal = DashboardAggregator.aggregate(
            listOf(f1, f2),
            DashboardFilter(
                selectedRoles = setOf("Piloto em Comando"),
                selectedModels = setOf("SR22"),
                ifrFilter = setOf(IfrFilterType.IFR_REAL)
            )
        )
        assertEquals(60, picSr22IfrReal.totalMinutes)
        assertEquals(1, picSr22IfrReal.flightCount)

        // If periodFilter is active, ifrFilter must be ignored by defensive guard
        val dayOnly = DashboardAggregator.aggregate(
            listOf(f1, f2),
            DashboardFilter(
                periodFilter = setOf(PeriodFilterType.NIGHT),
                ifrFilter = setOf(IfrFilterType.IFR_REAL)
            )
        )
        assertEquals(20, dayOnly.totalMinutes)
        assertEquals(1, dayOnly.flightCount)
    }

    @Test
    fun duplicateDetectorMatchesPhotoAgainstCivAndClockFlights() {
        val civExisting = FlightRecord(
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            date = "2026-12-03",
            aircraftRegistration = "PRAIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SICK",
            destinationIcao = "SI9J",
            totalDuration = DurationValue(67, null, DurationOriginFormat.HHMM),
            roleName = "Piloto em Comando"
        )

        val photoSameFlight = FlightRecord(
            source = FlightSource.LOGBOOK_PHOTO,
            isCivRegistered = false,
            date = "2026-12-03",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SICK",
            destinationIcao = "SI9J",
            engineStartUtc = "19:29",
            engineCutoffUtc = "20:36",
            totalDuration = DurationValue(66, 1.1, DurationOriginFormat.DECIMAL),
            roleName = "Piloto em Comando"
        )

        val photoNewFlight = photoSameFlight.copy(originIcao = "SI9J", destinationIcao = "SITA")

        val matches = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(photoSameFlight, photoNewFlight),
            existingFlights = listOf(civExisting)
        )
        assertEquals(PhotoMatchAction.ENRICH_CIV, matches[0].action)
        assertEquals(PhotoMatchAction.INSERT_NEW, matches[1].action)
    }

    @Test
    fun xltParserFiltersCadastradoHandlesMixedEncodingAndSimulators() {
        val htmlSample = """
            <table>
                <tr>
                    <td>Data</td><td>MatrÃ­cula</td><td>HabilitaÃ§Ã£o</td><td>Modelo</td>
                    <td>Piloto Participante(Canac-FunÃ§Ã£o)</td><td>Pousos</td><td>Origem</td><td>Destino</td>
                    <td>ObservaÃ§Ã£o</td><td>FunÃ§Ã£o</td><td>Diurno</td><td>Noturno</td>
                    <td>Naveg.</td><td>Inst.</td><td>Capota</td><td>Simulador</td>
                    <td>Milhas de NavegaÃ§Ã£o</td><td>TPX</td><td>Experimental</td><td>Status</td>
                    <td>Cadastrado</td><td>Data ExclusÃ£o Solicitada</td><td>Solicitante da ExclusÃ£o</td>
                </tr>
                <tr>
                    <td>03/12/2026</td><td>PRAIM</td><td>MNTE</td><td>SR22</td>
                    <td>-</td><td>1</td><td>SICK</td><td>SI9J</td>
                    <td></td><td>Piloto em Comando</td><td>01:07</td><td>00:00</td>
                    <td>00:51</td><td>00:00</td><td>00:00</td><td>00:00</td>
                    <td>101,40</td><td>N</td><td></td><td>CADASTRADO</td>
                    <td>03/12/2026 19:14</td><td></td><td></td>
                </tr>
                <tr>
                    <td>15/11/2025</td><td></td><td>IFRA</td><td></td>
                    <td>-</td><td>0</td><td></td><td></td>
                    <td></td><td>Piloto em Instrução</td><td>00:00</td><td>00:00</td>
                    <td>00:00</td><td>00:00</td><td>00:00</td><td>01:00</td>
                    <td>0,00</td><td>N</td><td></td><td>CADASTRADO</td>
                    <td>15/11/2025 10:00</td><td></td><td></td>
                </tr>
                <tr>
                    <td>01/11/2025</td><td>PRAIM</td><td>MNTE</td><td>SR22</td>
                    <td>-</td><td>1</td><td>SBBH</td><td>SITA</td>
                    <td></td><td>Piloto em Comando</td><td>01:00</td><td>00:00</td>
                    <td>00:45</td><td>00:00</td><td>00:00</td><td>00:00</td>
                    <td>120,00</td><td>N</td><td></td><td>EXCLUSÃO SOLICITADA</td>
                    <td>01/11/2025 10:00</td><td>02/11/2025 10:00</td><td>314238</td>
                </tr>
            </table>
        """.trimIndent()

        val result = AnacCivXltParser.parse(htmlSample.toByteArray(Charsets.ISO_8859_1))
        assertEquals(3, result.totalRowsRead)
        assertEquals(1, result.ignoredByStatusCount)
        assertEquals(2, result.records.size)

        val first = result.records[0]
        assertEquals("2026-12-03", first.date)
        assertEquals("PRAIM", first.aircraftRegistration)
        assertEquals(67, first.dayDuration.minutes)
        assertEquals(51, first.navigationDuration.minutes)
        assertEquals(101.40, first.navigationMiles ?: 0.0, 0.001)
        assertTrue(first.isCivRegistered)

        val sim = result.records[1]
        assertEquals("IFRA", sim.habilitacao)
        assertEquals(60, sim.simulatorDuration.minutes)
        assertEquals(0, sim.totalDuration.minutes)
        assertTrue(sim.isSimulatorOnly())
    }

    @Test
    fun xltParserReadsRealAnacFileIfPresentOnHost() {
        val realFile = File(
            "C:\\Users\\Leonardo\\.gemini\\antigravity\\brain\\8c5b50db-d52c-40c6-8698-8ebc7af5be1c\\.user_uploaded\\media_1796434456724_b921dd99.xlt"
        )
        if (realFile.exists()) {
            val res = AnacCivXltParser.parse(realFile.readBytes())
            assertEquals(368, res.records.size)
            assertEquals(25, res.ignoredByStatusCount)
            assertNull(res.records.first().engineStartUtc)
            assertEquals("Piloto em Comando", res.records.first().roleName)

            val summary = DashboardAggregator.aggregate(res.records, DashboardFilter())
            assertEquals(467 * 60 + 58, summary.totalMinutes)
            assertEquals(31 * 60, summary.totalSimulatorMinutes)
            assertEquals(366, summary.flightCount)

            val picIfrReal = DashboardAggregator.aggregate(
                res.records,
                DashboardFilter(
                    selectedRoles = setOf("Piloto em Comando"),
                    ifrFilter = setOf(IfrFilterType.IFR_REAL)
                )
            )
            assertEquals(47 * 60 + 53, picIfrReal.totalMinutes)
        }
    }

    @Test
    fun roleMapperDetectsGroundInstructorRoleVariants() {
        assertTrue(RoleMapper.isGroundInstructorRole("Instrutor de Voo em Solo"))
        assertTrue(RoleMapper.isGroundInstructorRole("Instrutor de voo em solo"))
        assertTrue(RoleMapper.isGroundInstructorRole("Instrutor de Vôo em Solo"))
        assertTrue(RoleMapper.isGroundInstructorRole("V2"))
        assertTrue(RoleMapper.isGroundInstructorRole("v2 - Instrutor de Voo em Solo"))

        assertFalse(RoleMapper.isGroundInstructorRole("Piloto em instrução solo"))
        assertFalse(RoleMapper.isGroundInstructorRole("Instrutor de Voo"))
        assertFalse(RoleMapper.isGroundInstructorRole("Instrutor de Voo - Observador"))
        assertFalse(RoleMapper.isGroundInstructorRole("Piloto em Comando"))
        assertFalse(RoleMapper.isGroundInstructorRole(""))
        assertFalse(RoleMapper.isGroundInstructorRole(null))
    }

    @Test
    fun dashboardAggregatorExcludesGroundInstructorFromTotalsWhilePreservingRecordDuration() {
        val picFlight = FlightRecord(
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            date = "2026-10-01",
            aircraftRegistration = "PRFAO",
            aircraftRegistrationNormalized = "PRFAO",
            aircraftModel = "150F",
            originIcao = "SDPW",
            destinationIcao = "SDPW",
            dayDuration = DurationValue(90, null, DurationOriginFormat.HHMM),
            ifrRealDuration = DurationValue(30, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(90, null, DurationOriginFormat.HHMM),
            roleName = "Piloto em Comando",
            landings = 1,
            navigationMiles = 50.0
        )
        val studentSoloFlight = picFlight.copy(
            roleName = "Piloto em instrução solo",
            dayDuration = DurationValue(45, null, DurationOriginFormat.HHMM),
            ifrRealDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(45, null, DurationOriginFormat.HHMM),
            landings = 2,
            navigationMiles = 20.0
        )
        val airborneInstructorFlight = picFlight.copy(
            roleName = "Instrutor de Voo",
            dayDuration = DurationValue(30, null, DurationOriginFormat.HHMM),
            ifrRealDuration = DurationValue(15, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(30, null, DurationOriginFormat.HHMM),
            landings = 1,
            navigationMiles = 10.0
        )
        val groundInstructorFlight = picFlight.copy(
            aircraftRegistration = "PRV2X",
            aircraftRegistrationNormalized = "PRV2X",
            aircraftModel = "152",
            dayDuration = DurationValue(60, null, DurationOriginFormat.HHMM),
            ifrRealDuration = DurationValue(60, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(60, null, DurationOriginFormat.HHMM),
            roleName = "Instrutor de Voo em Solo",
            landings = 2,
            navigationMiles = 99.0
        )

        assertTrue(groundInstructorFlight.isNonCountedGroundInstructor())
        assertEquals(60, groundInstructorFlight.effectiveTotalMinutes())

        val flights = listOf(
            picFlight,
            studentSoloFlight,
            airborneInstructorFlight,
            groundInstructorFlight
        )

        val summary = DashboardAggregator.aggregate(flights, DashboardFilter())
        assertEquals(165, summary.totalMinutes)
        assertEquals(3, summary.flightCount)
        assertEquals(4, summary.totalLandings)
        assertEquals(80.0, summary.totalNavigationMiles, 0.001)
        assertFalse(summary.availableRoles.contains("Instrutor de Voo em Solo"))
        assertFalse(summary.byRole.any { it.label == "Instrutor de Voo em Solo" })
        assertFalse(summary.byModel.any { it.label == "152" })
        assertTrue(summary.availableRoles.contains("Piloto em instrução solo"))
        assertTrue(summary.availableRoles.contains("Instrutor de Voo"))

        val daySummary = DashboardAggregator.aggregate(
            flights,
            DashboardFilter(periodFilter = setOf(PeriodFilterType.DAY))
        )
        assertEquals(165, daySummary.totalMinutes)
        assertEquals(3, daySummary.flightCount)

        val ifrSummary = DashboardAggregator.aggregate(
            flights,
            DashboardFilter(ifrFilter = setOf(IfrFilterType.IFR_REAL))
        )
        assertEquals(45, ifrSummary.totalMinutes)
        assertEquals(2, ifrSummary.flightCount)
    }

    @Test
    fun xltParserAndDashboardMatchSaciTotalsWhenGroundInstructorPresentOnHost() {
        val realFile = File(
            "C:\\Users\\Leonardo\\.gemini\\antigravity\\brain\\1ea86af3-be16-4014-bfa2-e0c1aee68ac9\\.user_uploaded\\media_1797246288445_df70df56.xls"
        )
        if (realFile.exists()) {
            val res = AnacCivXltParser.parse(realFile.readBytes())
            assertEquals(322, res.records.size)
            assertEquals(7, res.ignoredByStatusCount)

            val summary = DashboardAggregator.aggregate(res.records, DashboardFilter())
            assertEquals(422 * 60 + 1, summary.totalMinutes)
            assertEquals(39 * 60, summary.totalSimulatorMinutes)
            assertEquals(317, summary.flightCount)
            assertFalse(summary.availableRoles.contains("Instrutor de Voo em Solo"))
            assertFalse(summary.byRole.any { it.label == "Instrutor de Voo em Solo" })
        }
    }
}
