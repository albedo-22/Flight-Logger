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
        )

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
}
