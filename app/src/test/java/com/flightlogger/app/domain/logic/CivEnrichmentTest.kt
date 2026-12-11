package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CivEnrichmentTest {

    private fun civFlight(
        id: Long,
        date: String = "2026-11-30",
        origin: String = "SITA",
        dest: String = "SI9J",
        totalMinutes: Int = 36,
        engineStart: String? = null,
        engineCutoff: String? = null
    ): FlightRecord = FlightRecord(
        id = id,
        source = FlightSource.CIV_IMPORT,
        isCivRegistered = true,
        date = date,
        aircraftRegistration = "PRAIM",
        aircraftRegistrationNormalized = "PRAIM",
        aircraftModel = "SR22",
        originIcao = origin,
        destinationIcao = dest,
        engineStartUtc = engineStart,
        engineCutoffUtc = engineCutoff,
        dayDuration = DurationValue(totalMinutes, null, DurationOriginFormat.HHMM),
        totalDuration = DurationValue(totalMinutes, null, DurationOriginFormat.HHMM),
        roleName = "Piloto em Comando"
    )

    private fun photoCandidate(
        origin: String = "SITA",
        dest: String = "SI9J",
        totalDecimal: Double = 0.6,
        engineStart: String = "16:47",
        engineCutoff: String = "17:25",
        fuel: String? = "306L",
        pob: Int? = 1
    ): FlightRecord = FlightRecord(
        source = FlightSource.LOGBOOK_PHOTO,
        isCivRegistered = false,
        date = "2026-11-30",
        aircraftRegistration = "PR-AIM",
        aircraftRegistrationNormalized = "PRAIM",
        aircraftModel = "SR22",
        originIcao = origin,
        destinationIcao = dest,
        engineStartUtc = engineStart,
        engineCutoffUtc = engineCutoff,
        totalDuration = DurationValue((totalDecimal * 60).toInt(), totalDecimal, DurationOriginFormat.DECIMAL),
        roleName = "Piloto em Comando",
        fuelTotal = fuel,
        pob = pob
    )

    @Test
    fun matchesCivWithoutLogbookAsEnrichAndAlreadyCompleteAsSkipDuplicate() {
        val civMissing = civFlight(id = 10L)
        val civComplete = civFlight(
            id = 11L,
            origin = "SI9J",
            dest = "SBBH",
            totalMinutes = 133,
            engineStart = "17:52",
            engineCutoff = "20:05"
        ).copy(fuelTotal = "306L", pob = 1)

        val matches = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(
                photoCandidate(origin = "SITA", dest = "SI9J", totalDecimal = 0.6),
                photoCandidate(
                    origin = "SI9J",
                    dest = "SBBH",
                    totalDecimal = 2.2,
                    engineStart = "17:52",
                    engineCutoff = "20:05"
                )
            ),
            existingFlights = listOf(civMissing, civComplete)
        )

        assertEquals(PhotoMatchAction.ENRICH_CIV, matches[0].action)
        assertEquals(10L, matches[0].matchedFlight?.id)

        assertEquals(PhotoMatchAction.SKIP_DUPLICATE, matches[1].action)
        assertEquals(11L, matches[1].matchedFlight?.id)
    }

    @Test
    fun matchesIdenticalSameDayLegsOneToOneInOrder() {
        val leg1 = civFlight(id = 21L, origin = "SITA", dest = "SITA", totalMinutes = 30)
        val leg2 = civFlight(id = 22L, origin = "SITA", dest = "SITA", totalMinutes = 30)

        val cand1 = photoCandidate(
            origin = "SITA",
            dest = "SITA",
            totalDecimal = 0.5,
            engineStart = "13:00",
            engineCutoff = "13:30"
        )
        val cand2 = photoCandidate(
            origin = "SITA",
            dest = "SITA",
            totalDecimal = 0.5,
            engineStart = "15:00",
            engineCutoff = "15:30"
        )
        val cand3Extra = photoCandidate(
            origin = "SITA",
            dest = "SITA",
            totalDecimal = 0.5,
            engineStart = "17:00",
            engineCutoff = "17:30"
        )

        val matches = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(cand1, cand2, cand3Extra),
            existingFlights = listOf(leg1, leg2)
        )

        assertEquals(PhotoMatchAction.ENRICH_CIV, matches[0].action)
        assertEquals(21L, matches[0].matchedFlight?.id)

        assertEquals(PhotoMatchAction.ENRICH_CIV, matches[1].action)
        assertEquals(22L, matches[1].matchedFlight?.id)

        // Third flight on the same day has no remaining unmatched CIV flight -> INSERT_NEW
        assertEquals(PhotoMatchAction.INSERT_NEW, matches[2].action)
        assertNull(matches[2].matchedFlight)
    }

    @Test
    fun mixedPageRoutesCivMatchToEnrichAndNewFlightToInsertNew() {
        val civExisting = civFlight(id = 30L, origin = "SITA", dest = "SI9J", totalMinutes = 38)
        val c1 = photoCandidate(origin = "SITA", dest = "SI9J", totalDecimal = 0.6)
        val c2New = photoCandidate(
            origin = "SI9J",
            dest = "SBBH",
            totalDecimal = 2.2,
            engineStart = "17:52",
            engineCutoff = "20:05"
        )

        val matches = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(c1, c2New),
            existingFlights = listOf(civExisting)
        )

        assertEquals(PhotoMatchAction.ENRICH_CIV, matches[0].action)
        assertEquals(30L, matches[0].matchedFlight?.id)

        assertEquals(PhotoMatchAction.INSERT_NEW, matches[1].action)
        assertNull(matches[1].matchedFlight)
    }

    @Test
    fun mergeWithIncomingLogbookPatchPreservesExistingAndFillsMissing() {
        val existing = civFlight(id = 40L).copy(
            fuelTotal = "280L",
            pob = null,
            engineStartUtc = null,
            engineCutoffUtc = null,
            maintenanceRemainingHours = null
        )
        assertTrue(existing.hasMissingLogbookData())

        val incoming = LogbookEnrichmentPatch(
            engineStartUtc = "16:47",
            takeoffUtc = "16:57",
            landingUtc = "17:23",
            engineCutoffUtc = "17:25",
            fuelTotal = "306L",
            pob = 3,
            cycles = 1,
            maintenanceRemainingHours = 5.9
        )

        val merged = existing.mergeWithIncomingLogbookPatch(incoming)
        assertEquals("280L", merged.fuelTotal) // preserved existing
        assertEquals(3, merged.pob) // filled missing
        assertEquals("16:47", merged.engineStartUtc)
        assertEquals("17:25", merged.engineCutoffUtc)
        assertEquals(5.9, merged.maintenanceRemainingHours ?: 0.0, 0.001)

        val afterEnrich = existing.copy(
            engineStartUtc = merged.engineStartUtc,
            engineCutoffUtc = merged.engineCutoffUtc
        )
        assertFalse(afterEnrich.hasMissingLogbookData())
    }

    @Test
    fun clockedCivFlightDetectsComplementaryAndDifferentLogbookFields() {
        val clockedCiv = civFlight(
            id = 50L,
            origin = "SITA",
            dest = "SI9J",
            totalMinutes = 38,
            engineStart = "16:47",
            engineCutoff = "17:25"
        ).copy(
            takeoffUtc = "16:57",
            landingUtc = "17:23",
            fuelTotal = "300L",
            pob = 1
        )

        val photoWithComplementary = photoCandidate(
            origin = "SITA",
            dest = "SI9J",
            totalDecimal = 0.6,
            engineStart = "16:47",
            engineCutoff = "17:25",
            fuel = "300L",
            pob = 1
        ).copy(
            takeoffUtc = "16:57",
            landingUtc = "17:23",
            occurrencesNote = "Pouso com vento de través"
        )

        val compMatch = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(photoWithComplementary),
            existingFlights = listOf(clockedCiv)
        ).single()
        assertEquals(PhotoMatchAction.ENRICH_CIV, compMatch.action)
        assertEquals(1, compMatch.fieldDiffs.size)
        assertEquals(PhotoFieldDiffKind.COMPLEMENTARY, compMatch.fieldDiffs.single().kind)
        assertEquals("Ocorrência(s)", compMatch.fieldDiffs.single().fieldLabel)

        val photoWithDifferent = photoCandidate(
            origin = "SITA",
            dest = "SI9J",
            totalDecimal = 0.6,
            engineStart = "16:47",
            engineCutoff = "17:25",
            fuel = "306L",
            pob = 1
        ).copy(
            takeoffUtc = "16:57",
            landingUtc = "17:22"
        )

        val diffMatch = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(photoWithDifferent),
            existingFlights = listOf(clockedCiv)
        ).single()
        assertEquals(PhotoMatchAction.ENRICH_CIV, diffMatch.action)
        assertTrue(diffMatch.fieldDiffs.all { it.kind == PhotoFieldDiffKind.DIFFERENT })
        assertEquals(setOf("Pouso", "Combustível"), diffMatch.fieldDiffs.map { it.fieldLabel }.toSet())
    }

    @Test
    fun existingNonCivFlightSkipsWhenIdenticalAndUpdatesOnComplementaryOrDifferentFields() {
        val existingNonCiv = FlightRecord(
            id = 60L,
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
            totalDuration = DurationValue(38, 0.6, DurationOriginFormat.DECIMAL),
            roleName = "Piloto em Comando",
            landings = 1,
            fuelTotal = "306L",
            pob = 1
        )

        val writtenIdentical = ExtractedWrittenTotals(
            diurno = FlightTimeCalculator.parseDurationText("0.6"),
            vfr = FlightTimeCalculator.parseDurationText("0.6"),
            total = FlightTimeCalculator.parseDurationText("0.6")
        )

        val identicalPhoto = photoCandidate(
            origin = "SITA",
            dest = "SI9J",
            totalDecimal = 0.6,
            engineStart = "16:47",
            engineCutoff = "17:25",
            fuel = "306 L", // whitespace normalized
            pob = 1
        ).copy(
            takeoffUtc = "16:57",
            landingUtc = "17:23"
        )

        val identicalMatch = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(identicalPhoto),
            existingFlights = listOf(existingNonCiv),
            writtenTotalsList = listOf(writtenIdentical),
            explicitLandingsList = listOf(true)
        ).single()
        assertEquals(PhotoMatchAction.SKIP_DUPLICATE, identicalMatch.action)
        assertTrue(identicalMatch.fieldDiffs.isEmpty())

        val complementaryPhoto = identicalPhoto.copy(cargo = "15kg")
        val compMatch = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(complementaryPhoto),
            existingFlights = listOf(existingNonCiv),
            writtenTotalsList = listOf(writtenIdentical),
            explicitLandingsList = listOf(true)
        ).single()
        assertEquals(PhotoMatchAction.UPDATE_EXISTING, compMatch.action)
        assertEquals(PhotoFieldDiffKind.COMPLEMENTARY, compMatch.fieldDiffs.single().kind)
        assertEquals("Carga", compMatch.fieldDiffs.single().fieldLabel)

        val differentPhoto = identicalPhoto.copy(
            landingUtc = "17:24",
            fuelTotal = "310L",
            landings = 2,
            observations = "Voo local"
        )
        val writtenChanged = ExtractedWrittenTotals(
            diurno = FlightTimeCalculator.parseDurationText("0.7"),
            vfr = FlightTimeCalculator.parseDurationText("0.6"),
            total = FlightTimeCalculator.parseDurationText("0.6")
        )
        val diffMatch = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(differentPhoto),
            existingFlights = listOf(existingNonCiv),
            writtenTotalsList = listOf(writtenChanged),
            explicitLandingsList = listOf(true)
        ).single()
        assertEquals(PhotoMatchAction.UPDATE_EXISTING, diffMatch.action)
        val labels = diffMatch.fieldDiffs.map { it.fieldLabel }.toSet()
        assertEquals(setOf("Pouso", "Combustível", "Pousos", "Observação", "Diurno"), labels)
    }

    @Test
    fun otherCanacFlightSkipsWhenIdenticalAndUpdatesWhenOccurrenceAdded() {
        val existingOther = FlightRecord(
            id = 70L,
            source = FlightSource.LOGBOOK_PHOTO,
            isCivRegistered = false,
            isOtherCanacFlight = true,
            date = "2026-11-30",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            originIcao = "SITA",
            destinationIcao = "SI9J",
            engineStartUtc = "10:00",
            engineCutoffUtc = "11:00",
            totalDuration = DurationValue(60, 1.0, DurationOriginFormat.DECIMAL),
            roleName = "Piloto em Comando",
            landings = 1
        )

        val incomingSame = photoCandidate(
            origin = "SITA",
            dest = "SI9J",
            totalDecimal = 1.0,
            engineStart = "10:00",
            engineCutoff = "11:00",
            fuel = null,
            pob = null
        ).copy(isOtherCanacFlight = true)

        val sameMatch = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(incomingSame),
            existingFlights = listOf(existingOther)
        ).single()
        assertEquals(PhotoMatchAction.SKIP_DUPLICATE, sameMatch.action)

        val incomingWithOccurrence = incomingSame.copy(occurrencesNote = "Check de rotina")
        val updatedMatch = DuplicateDetector.matchPhotoFlights(
            candidates = listOf(incomingWithOccurrence),
            existingFlights = listOf(existingOther)
        ).single()
        assertEquals(PhotoMatchAction.UPDATE_EXISTING, updatedMatch.action)
        assertEquals("Ocorrência(s)", updatedMatch.fieldDiffs.single().fieldLabel)
        assertEquals(PhotoFieldDiffKind.COMPLEMENTARY, updatedMatch.fieldDiffs.single().kind)
    }

    @Test
    fun applyIncomingPhotoLogbookPatchUpdatesNonBlankAndPreservesExistingWhenBlank() {
        val existing = civFlight(id = 80L).copy(
            fuelTotal = "280L",
            pob = 2,
            cargo = "10kg"
        )
        val incoming = LogbookEnrichmentPatch(
            engineStartUtc = "16:47",
            engineCutoffUtc = "17:25",
            fuelTotal = "306L",
            pob = null,
            cargo = "  "
        )
        val applied = existing.applyIncomingPhotoLogbookPatch(incoming)
        assertEquals("306L", applied.fuelTotal)
        assertEquals(2, applied.pob)
        assertEquals("10kg", applied.cargo)
        assertEquals("16:47", applied.engineStartUtc)
        assertEquals("17:25", applied.engineCutoffUtc)
    }
}
