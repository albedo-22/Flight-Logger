package com.flightlogger.app.domain.logic

import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightSource
import java.util.Locale
import kotlin.math.abs

enum class CivDeletionReason {
    EXCLUSION_STATUS_IN_XLT,
    MISSING_FROM_XLT
}

data class CivDeletionCandidate(
    val existingFlight: FlightRecord,
    val reason: CivDeletionReason,
    val selectedForDeletion: Boolean = true,
    val transfersLogbookData: Boolean = false
)

data class CivMergeCandidate(
    val xltFlight: FlightRecord,
    val localFlight: FlightRecord,
    val mergedRecord: FlightRecord,
    val warnings: List<ValidationWarning>,
    val fromDeletedCivTransfer: Boolean = false,
    val selectedToMerge: Boolean = true,
    val selectedForImport: Boolean = true
)

data class CivReconciliationPlan(
    val alreadyUpToDateCount: Int,
    val deletions: List<CivDeletionCandidate>,
    val mergesWithLocalFlights: List<CivMergeCandidate>,
    val brandNewCivFlights: List<FlightRecord>,
    val ignoredByStatusCount: Int
) {
    val requiresReview: Boolean
        get() = deletions.isNotEmpty() || mergesWithLocalFlights.isNotEmpty()
}

object CivXltReconciler {

    fun hasEnrichedLogbookData(f: FlightRecord): Boolean {
        return f.hasLogbookClockTimes() ||
            !f.fuelTotal.isNullOrBlank() ||
            f.logbookLineNumber != null ||
            !f.occurrencesNote.isNullOrBlank()
    }

    fun mergeCivWithLogbookFields(
        civFlight: FlightRecord,
        logbookSource: FlightRecord,
        keepExistingId: Boolean
    ): FlightRecord {
        fun pickStr(a: String?, b: String?): String? =
            a?.takeIf { it.isNotBlank() } ?: b?.takeIf { it.isNotBlank() }

        val patch = logbookSource.toLogbookEnrichmentPatch()
        return civFlight.copy(
            id = if (keepExistingId) logbookSource.id else 0L,
            source = FlightSource.CIV_IMPORT,
            isCivRegistered = true,
            isOtherCanacFlight = false,
            createdAtMillis = if (keepExistingId) logbookSource.createdAtMillis else civFlight.createdAtMillis,
            engineStartUtc = pickStr(patch.engineStartUtc, civFlight.engineStartUtc),
            takeoffUtc = pickStr(patch.takeoffUtc, civFlight.takeoffUtc),
            landingUtc = pickStr(patch.landingUtc, civFlight.landingUtc),
            engineCutoffUtc = pickStr(patch.engineCutoffUtc, civFlight.engineCutoffUtc),
            fuelTotal = pickStr(patch.fuelTotal, civFlight.fuelTotal),
            pob = patch.pob ?: civFlight.pob,
            cargo = pickStr(patch.cargo, civFlight.cargo),
            cycles = patch.cycles ?: civFlight.cycles,
            natureza = pickStr(patch.natureza, civFlight.natureza),
            pilotCanac = pickStr(patch.pilotCanac, civFlight.pilotCanac),
            aircraftManufacturer = pickStr(patch.aircraftManufacturer, civFlight.aircraftManufacturer),
            aircraftSerialNumber = pickStr(patch.aircraftSerialNumber, civFlight.aircraftSerialNumber),
            aircraftCategory = pickStr(patch.aircraftCategory, civFlight.aircraftCategory),
            logbookNumber = pickStr(patch.logbookNumber, civFlight.logbookNumber),
            logbookPageNumber = pickStr(patch.logbookPageNumber, civFlight.logbookPageNumber),
            logbookLineNumber = patch.logbookLineNumber ?: civFlight.logbookLineNumber,
            maintenanceNextType = pickStr(patch.maintenanceNextType, civFlight.maintenanceNextType),
            maintenanceNextAtHours = patch.maintenanceNextAtHours ?: civFlight.maintenanceNextAtHours,
            maintenanceRemainingHours = patch.maintenanceRemainingHours ?: civFlight.maintenanceRemainingHours,
            occurrencesNote = pickStr(patch.occurrencesNote, civFlight.occurrencesNote),
            photoUri = pickStr(patch.photoUri, civFlight.photoUri)
        )
    }

    fun validateLocalAgainstXlt(
        xltFlight: FlightRecord,
        localFlight: FlightRecord,
        checkWrittenTotals: Boolean
    ): List<ValidationWarning> {
        val writtenTotals = if (checkWrittenTotals) {
            ExtractedWrittenTotals(
                diurno = localFlight.dayDuration.takeIf { !it.isEmpty },
                noturno = localFlight.nightDuration.takeIf { !it.isEmpty },
                vfr = localFlight.vfrDuration.takeIf { !it.isEmpty },
                ifrReal = localFlight.ifrRealDuration.takeIf { !it.isEmpty },
                ifrSobCapota = localFlight.ifrHoodDuration.takeIf { !it.isEmpty },
                total = localFlight.totalDuration.takeIf { !it.isEmpty }
            )
        } else {
            null
        }

        val warnings = LogbookValidationEngine.validateAgainstCiv(
            civFlight = xltFlight,
            patch = localFlight.toLogbookEnrichmentPatch(),
            writtenTotals = writtenTotals
        ).toMutableList()

        if (checkWrittenTotals) {
            if (localFlight.roleName.isNotBlank() &&
                !localFlight.roleName.trim().equals(xltFlight.roleName.trim(), ignoreCase = true)
            ) {
                warnings.add(
                    ValidationWarning(
                        field = "Função",
                        message = "Função no diário (${localFlight.roleName}) diverge da CIV (${xltFlight.roleName}).",
                        isCritical = false
                    )
                )
            }
            if (localFlight.landings != xltFlight.landings) {
                warnings.add(
                    ValidationWarning(
                        field = "Pousos",
                        message = "Pousos no diário (${localFlight.landings}) divergem da CIV (${xltFlight.landings}).",
                        isCritical = false
                    )
                )
            }
        }
        return warnings
    }

    fun reconcile(
        parsed: XltImportResult,
        existingFlights: List<FlightRecord>
    ): CivReconciliationPlan {
        // Pool of CADASTRADO records from the XLT grouped by full signature
        val xltPoolBySig = linkedMapOf<String, MutableList<FlightRecord>>()
        parsed.records.forEach { rec ->
            val sig = DuplicateDetector.civSignature(rec)
            xltPoolBySig.getOrPut(sig) { mutableListOf() }.add(rec)
        }

        val excludedFullSigs = parsed.excludedRecords.map { DuplicateDetector.civSignature(it) }.toSet()
        val excludedCoreSigs = parsed.excludedRecords.map { DuplicateDetector.civSignatureWithoutTimestamp(it) }.toSet()

        var alreadyUpToDateCount = 0
        val deletions = mutableListOf<CivDeletionCandidate>()

        // 1. Reconcile existing CIV_IMPORT flights against CADASTRADO + EXCLUSÃO SOLICITADA
        val civImports = existingFlights.filter { it.source == FlightSource.CIV_IMPORT }.sortedBy { it.id }
        for (existing in civImports) {
            val sig = DuplicateDetector.civSignature(existing)
            val list = xltPoolBySig[sig]
            if (!list.isNullOrEmpty()) {
                list.removeAt(0)
                alreadyUpToDateCount++
            } else {
                val coreSig = DuplicateDetector.civSignatureWithoutTimestamp(existing)
                val reason = if (excludedFullSigs.contains(sig) || excludedCoreSigs.contains(coreSig)) {
                    CivDeletionReason.EXCLUSION_STATUS_IN_XLT
                } else {
                    CivDeletionReason.MISSING_FROM_XLT
                }
                deletions.add(CivDeletionCandidate(existingFlight = existing, reason = reason))
            }
        }

        val unmatchedXlt = xltPoolBySig.values.flatten().toMutableList()

        // 2. Also match manually-marked CIV flights (non-CIV_IMPORT, isCivRegistered == true)
        val manuallyMarkedCiv = existingFlights
            .filter { it.source != FlightSource.CIV_IMPORT && it.isCivRegistered && it.isUserFlight() }
            .sortedBy { it.id }

        for (existing in manuallyMarkedCiv) {
            val coreSig = DuplicateDetector.civSignatureWithoutTimestamp(existing)
            val matchIdx = unmatchedXlt.indexOfFirst { DuplicateDetector.civSignatureWithoutTimestamp(it) == coreSig }
            if (matchIdx >= 0) {
                unmatchedXlt.removeAt(matchIdx)
                alreadyUpToDateCount++
            } else if (excludedCoreSigs.contains(coreSig)) {
                deletions.add(
                    CivDeletionCandidate(
                        existingFlight = existing,
                        reason = CivDeletionReason.EXCLUSION_STATUS_IN_XLT
                    )
                )
            }
        }

        // 3. Match unmatched CADASTRADO XLT flights against pending local user flights (LOGBOOK_PHOTO / MANUAL)
        val pendingLocals = existingFlights
            .filter { !it.isCivRegistered && it.isUserFlight() && !it.isSimulatorOnly() }
            .sortedBy { it.id }
            .toMutableList()

        val mergesWithLocal = mutableListOf<CivMergeCandidate>()
        val stillUnmatchedXlt = mutableListOf<FlightRecord>()

        for (xlt in unmatchedXlt) {
            if (xlt.isSimulatorOnly()) {
                stillUnmatchedXlt.add(xlt)
                continue
            }
            val xltReg = DuplicateDetector.normalizeRegistration(xlt.aircraftRegistration)
            val xltOrig = xlt.originIcao.trim().uppercase(Locale.US)
            val xltDest = xlt.destinationIcao.trim().uppercase(Locale.US)
            val xltTotal = xlt.effectiveTotalMinutes()

            val bestLocal = pendingLocals
                .filter { local ->
                    local.date == xlt.date &&
                        DuplicateDetector.normalizeRegistration(local.aircraftRegistration) == xltReg &&
                        local.originIcao.trim().equals(xltOrig, ignoreCase = true) &&
                        local.destinationIcao.trim().equals(xltDest, ignoreCase = true)
                }
                .minByOrNull { local -> abs(local.effectiveTotalMinutes() - xltTotal) }

            if (bestLocal != null) {
                pendingLocals.remove(bestLocal)
                val merged = mergeCivWithLogbookFields(xlt, bestLocal, keepExistingId = true)
                val warnings = validateLocalAgainstXlt(xlt, bestLocal, checkWrittenTotals = true)
                mergesWithLocal.add(
                    CivMergeCandidate(
                        xltFlight = xlt,
                        localFlight = bestLocal,
                        mergedRecord = merged,
                        warnings = warnings,
                        fromDeletedCivTransfer = false
                    )
                )
            } else {
                stillUnmatchedXlt.add(xlt)
            }
        }

        // 4. For remaining brand-new XLT flights, check if a deleted CIV flight on the same date/reg/route has enriched logbook data to transfer
        val brandNewCiv = mutableListOf<FlightRecord>()
        val usedDeletionIndicesForTransfer = mutableSetOf<Int>()

        for (xlt in stillUnmatchedXlt) {
            if (xlt.isSimulatorOnly()) {
                brandNewCiv.add(xlt)
                continue
            }
            val xltReg = DuplicateDetector.normalizeRegistration(xlt.aircraftRegistration)
            val xltOrig = xlt.originIcao.trim().uppercase(Locale.US)
            val xltDest = xlt.destinationIcao.trim().uppercase(Locale.US)
            val xltTotal = xlt.effectiveTotalMinutes()

            val bestDelIdx = deletions.indices
                .filter { idx ->
                    if (usedDeletionIndicesForTransfer.contains(idx)) return@filter false
                    val delFlight = deletions[idx].existingFlight
                    hasEnrichedLogbookData(delFlight) &&
                        delFlight.date == xlt.date &&
                        DuplicateDetector.normalizeRegistration(delFlight.aircraftRegistration) == xltReg &&
                        delFlight.originIcao.trim().equals(xltOrig, ignoreCase = true) &&
                        delFlight.destinationIcao.trim().equals(xltDest, ignoreCase = true)
                }
                .minByOrNull { idx -> abs(deletions[idx].existingFlight.effectiveTotalMinutes() - xltTotal) }

            if (bestDelIdx != null) {
                usedDeletionIndicesForTransfer.add(bestDelIdx)
                val delCandidate = deletions[bestDelIdx]
                deletions[bestDelIdx] = delCandidate.copy(transfersLogbookData = true)

                val merged = mergeCivWithLogbookFields(xlt, delCandidate.existingFlight, keepExistingId = false)
                val warnings = validateLocalAgainstXlt(xlt, delCandidate.existingFlight, checkWrittenTotals = false)
                mergesWithLocal.add(
                    CivMergeCandidate(
                        xltFlight = xlt,
                        localFlight = delCandidate.existingFlight,
                        mergedRecord = merged,
                        warnings = warnings,
                        fromDeletedCivTransfer = true
                    )
                )
            } else {
                brandNewCiv.add(xlt)
            }
        }

        return CivReconciliationPlan(
            alreadyUpToDateCount = alreadyUpToDateCount,
            deletions = deletions,
            mergesWithLocalFlights = mergesWithLocal,
            brandNewCivFlights = brandNewCiv,
            ignoredByStatusCount = parsed.ignoredByStatusCount
        )
    }
}
