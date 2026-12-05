package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CivXltReconcilerTest {

    private fun civFlight(
        id: Long,
        date: String = "2026-11-30",
        origin: String = "SITA",
        dest: String = "SI9J",
        dayMin: Int = 38,
        navMin: Int = 26,
        role: String = "Piloto em Comando",
        landings: Int = 1,
        registeredAt: String = "01/12/2026 10:00"
    ) = FlightRecord(
        id = id,
        source = FlightSource.CIV_IMPORT,
        isCivRegistered = true,
        civRegisteredAt = registeredAt,
        date = date,
        aircraftRegistration = "PRAIM",
        aircraftRegistrationNormalized = "PRAIM",
        aircraftModel = "SR22",
        originIcao = origin,
        destinationIcao = dest,
        dayDuration = DurationValue(dayMin, null, DurationOriginFormat.HHMM),
        nightDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
        vfrDuration = DurationValue(dayMin, null, DurationOriginFormat.HHMM),
        ifrRealDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
        ifrHoodDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
        totalDuration = DurationValue(dayMin, null, DurationOriginFormat.HHMM),
        navigationDuration = DurationValue(navMin, null, DurationOriginFormat.HHMM),
        simulatorDuration = DurationValue(0, null, DurationOriginFormat.HHMM),
        roleName = role,
        landings = landings
    )

    @Test
    fun reconcileDetectsExcludedAndMissingCivFlightsAndMergesWithPendingLogbookFlight() {
        val wrongCivInDb = civFlight(id = 10L, dayMin = 50, navMin = 35, landings = 2)
        val pendingPhotoInDb = FlightRecord(
            id = 25L,
            source = FlightSource.LOGBOOK_PHOTO,
            isCivRegistered = false,
            date = "2026-11-30",
            aircraftRegistration = "PR-AIM",
            aircraftRegistrationNormalized = "PRAIM",
            aircraftModel = "SR22",
            logbookPageNumber = "35",
            logbookLineNumber = 1,
            originIcao = "SITA",
            destinationIcao = "SI9J",
            engineStartUtc = "16:47",
            takeoffUtc = "16:57",
            landingUtc = "17:23",
            engineCutoffUtc = "17:25",
            dayDuration = DurationValue(36, 0.6, DurationOriginFormat.DECIMAL),
            vfrDuration = DurationValue(36, 0.6, DurationOriginFormat.DECIMAL),
            totalDuration = DurationValue(38, null, DurationOriginFormat.CALCULATED),
            navigationDuration = DurationValue(26, null, DurationOriginFormat.CALCULATED),
            roleName = "Piloto em Comando",
            fuelTotal = "306L",
            pob = 1,
            landings = 1
        )
        val missingOldCivInDb = civFlight(id = 11L, date = "2026-10-10", registeredAt = "11/10/2026 09:00")

        val correctedCivInXlt = civFlight(
            id = 0L,
            dayMin = 38,
            navMin = 26,
            landings = 1,
            registeredAt = "05/12/2026 14:00"
        )
        val parsed = XltImportResult(
            records = listOf(correctedCivInXlt),
            totalRowsRead = 2,
            ignoredByStatusCount = 1,
            excludedRecords = listOf(wrongCivInDb.copy(id = 0L))
        )

        val plan = CivXltReconciler.reconcile(
            parsed = parsed,
            existingFlights = listOf(wrongCivInDb, pendingPhotoInDb, missingOldCivInDb)
        )

        assertTrue(plan.requiresReview)
        assertEquals(0, plan.alreadyUpToDateCount)
        assertEquals(2, plan.deletions.size)
        assertEquals(CivDeletionReason.EXCLUSION_STATUS_IN_XLT, plan.deletions[0].reason)
        assertEquals(10L, plan.deletions[0].existingFlight.id)
        assertEquals(CivDeletionReason.MISSING_FROM_XLT, plan.deletions[1].reason)
        assertEquals(11L, plan.deletions[1].existingFlight.id)

        assertEquals(1, plan.mergesWithLocalFlights.size)
        val merge = plan.mergesWithLocalFlights.single()
        assertFalse(merge.fromDeletedCivTransfer)
        assertTrue(merge.warnings.isEmpty())
        assertEquals(25L, merge.mergedRecord.id)
        assertTrue(merge.mergedRecord.isCivRegistered)
        assertEquals(FlightSource.CIV_IMPORT, merge.mergedRecord.source)
        assertEquals(38, merge.mergedRecord.effectiveTotalMinutes())
        assertEquals("16:47", merge.mergedRecord.engineStartUtc)
        assertEquals("306L", merge.mergedRecord.fuelTotal)
        assertEquals(1, merge.mergedRecord.logbookLineNumber)
        assertTrue(plan.brandNewCivFlights.isEmpty())
    }

    @Test
    fun reconcileShowsDivergencesWhenPendingPhotoFlightDiffersFromCorrectedXlt() {
        val pendingPhoto = FlightRecord(
            id = 30L,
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
            engineCutoffUtc = "17:26", // 00:39 (diverges 1 min from CIV 00:38)
            dayDuration = DurationValue(38, null, DurationOriginFormat.HHMM),
            vfrDuration = DurationValue(38, null, DurationOriginFormat.HHMM),
            totalDuration = DurationValue(39, null, DurationOriginFormat.CALCULATED),
            roleName = "Co-Piloto", // diverges from PIC
            landings = 2 // diverges from 1
        )
        val correctedXlt = civFlight(id = 0L, dayMin = 38, navMin = 26, role = "Piloto em Comando", landings = 1)
        val parsed = XltImportResult(records = listOf(correctedXlt), totalRowsRead = 1, ignoredByStatusCount = 0)

        val plan = CivXltReconciler.reconcile(parsed, listOf(pendingPhoto))
        assertTrue(plan.requiresReview)
        val merge = plan.mergesWithLocalFlights.single()
        assertTrue(merge.warnings.any { it.field == "Acion. → Corte" && it.isCritical })
        assertTrue(merge.warnings.any { it.field == "Função" })
        assertTrue(merge.warnings.any { it.field == "Pousos" })
        // Merged record always keeps official CIV immutable fields
        assertEquals(38, merge.mergedRecord.effectiveTotalMinutes())
        assertEquals("Piloto em Comando", merge.mergedRecord.roleName)
        assertEquals(1, merge.mergedRecord.landings)
        assertEquals("16:47", merge.mergedRecord.engineStartUtc)
    }

    @Test
    fun reconcileTransfersLogbookDataFromDeletedCivFlightWhenNoPendingFlightExists() {
        val enrichedDeletedCiv = civFlight(id = 40L, dayMin = 50, navMin = 35).copy(
            engineStartUtc = "16:47",
            takeoffUtc = "16:57",
            landingUtc = "17:23",
            engineCutoffUtc = "17:25",
            fuelTotal = "306L",
            logbookPageNumber = "35",
            logbookLineNumber = 2,
            occurrencesNote = "Rasura linha 02"
        )
        val correctedXlt = civFlight(id = 0L, dayMin = 38, navMin = 26, registeredAt = "05/12/2026 14:30")
        val parsed = XltImportResult(
            records = listOf(correctedXlt),
            totalRowsRead = 2,
            ignoredByStatusCount = 1,
            excludedRecords = listOf(enrichedDeletedCiv.copy(id = 0L))
        )

        val plan = CivXltReconciler.reconcile(parsed, listOf(enrichedDeletedCiv))
        assertTrue(plan.requiresReview)
        assertEquals(1, plan.deletions.size)
        assertTrue(plan.deletions.single().transfersLogbookData)

        val merge = plan.mergesWithLocalFlights.single()
        assertTrue(merge.fromDeletedCivTransfer)
        assertTrue(merge.warnings.isEmpty())
        assertEquals(0L, merge.mergedRecord.id)
        assertEquals("16:47", merge.mergedRecord.engineStartUtc)
        assertEquals("306L", merge.mergedRecord.fuelTotal)
        assertEquals(2, merge.mergedRecord.logbookLineNumber)
        assertEquals("Rasura linha 02", merge.mergedRecord.occurrencesNote)
        assertEquals(38, merge.mergedRecord.effectiveTotalMinutes())
    }

    @Test
    fun reconcileDoesNotRequireReviewForPurelyNewOrAlreadyUpToDateImports() {
        val existing = civFlight(id = 1L, date = "2026-11-29")
        val brandNew = civFlight(id = 0L, date = "2026-12-01")
        val parsed = XltImportResult(
            records = listOf(existing.copy(id = 0L), brandNew),
            totalRowsRead = 2,
            ignoredByStatusCount = 0
        )

        val plan = CivXltReconciler.reconcile(parsed, listOf(existing))
        assertFalse(plan.requiresReview)
        assertEquals(1, plan.alreadyUpToDateCount)
        assertTrue(plan.deletions.isEmpty())
        assertTrue(plan.mergesWithLocalFlights.isEmpty())
        assertEquals(1, plan.brandNewCivFlights.size)
    }

    @Test
    fun xltParserExtractsBothRegisteredAndExcludedRowsOnRealHostFile() {
        val realXlt = File("C:/Users/Leonardo/.gemini/antigravity/brain/8c5b50db-d52c-40c6-8698-8ebc7af5be1c/.user_uploaded/media_1796434456724_b921dd99.xlt")
        if (!realXlt.exists()) return
        val result = AnacCivXltParser.parse(realXlt.readBytes())
        assertEquals(368, result.records.size)
        assertEquals(25, result.excludedRecords.size)
    }
}
