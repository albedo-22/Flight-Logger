package com.flightlogger.app.data.remote

import com.flightlogger.app.domain.logic.AircraftHealthEvaluator
import com.flightlogger.app.domain.logic.DuplicateDetector
import com.flightlogger.app.domain.logic.ExtractedWrittenTotals
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.domain.logic.LogbookValidationEngine
import com.flightlogger.app.domain.logic.OccurrenceResolver
import com.flightlogger.app.domain.logic.PhotoMatchAction
import com.flightlogger.app.domain.logic.RoleMapper
import com.flightlogger.app.domain.logic.ValidationWarning
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightRule
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import com.flightlogger.app.domain.model.VorCheckRecord
import java.util.Locale

data class ReviewVorCheckDraft(
    val record: VorCheckRecord,
    val selectedForSave: Boolean = true
)

data class ReviewFlightCandidate(
    val lineNumber: Int,
    val record: FlightRecord,
    val action: PhotoMatchAction = PhotoMatchAction.INSERT_NEW,
    val matchedCivFlight: FlightRecord? = null,
    val alternativeCivCandidates: List<FlightRecord> = emptyList(),
    val enrichmentPatch: LogbookEnrichmentPatch = LogbookEnrichmentPatch(),
    val isDuplicate: Boolean = false,
    val selectedForImport: Boolean = true,
    val deceaOriginSunriseUtc: String? = null,
    val deceaDestSunsetUtc: String? = null,
    val deceaLookupNote: String? = null,
    val writtenTotals: ExtractedWrittenTotals? = null,
    val validationWarnings: List<ValidationWarning> = emptyList(),
    val isFetchingDecea: Boolean = false
)

data class ProcessedLogbookPage(
    val pageHeader: ExtractedLogbookPage,
    val candidates: List<ReviewFlightCandidate>,
    val otherCanacCount: Int,
    val detectedVorCheck: ReviewVorCheckDraft? = null
)

class LogbookPageProcessor(
    private val deceaApiClient: DeceaApiClient
) {
    private data class DraftLine(
        val pageIndex: Int,
        val line: ExtractedLogbookLine,
        val lineNumber: Int,
        val draftRecord: FlightRecord,
        val writtenTotals: ExtractedWrittenTotals
    )

    suspend fun processExtractedPage(
        page: ExtractedLogbookPage,
        photoUriString: String?,
        settings: AppSettings,
        existingFlights: List<FlightRecord>
    ): ProcessedLogbookPage {
        val userCanac = settings.canac.trim().filter { it.isDigit() }.ifEmpty { settings.canac.trim() }

        // 1. Compute decimal total for EVERY filled row on the page (for accurate airframe maintenance balance)
        val allLineTotalsDecimal: List<Double?> = page.voos.map { line ->
            val explicitTotal = FlightTimeCalculator.parseDurationText(line.total)
            if (explicitTotal != null) {
                explicitTotal.originalDecimal ?: FlightTimeCalculator.minutesToDecimal1(explicitTotal.minutes)
            } else {
                val totalMin = FlightTimeCalculator.calculateTotalMinutes(line.partidaUtc, line.corteUtc)
                totalMin?.let { FlightTimeCalculator.minutesToDecimal1(it) }
            }
        }

        val progressiveRemaining = FlightTimeCalculator.calculateProgressiveMaintenanceHours(
            previousAirframeHours = page.horasCelulaAnterior,
            nextMaintenanceAtHours = page.horasProximaManutencao,
            allPageLineTotalsDecimal = allLineTotalsDecimal
        )

        val crewRoleByCanac = page.tripulacaoApresentacao
            .filter { !it.canac.isNullOrBlank() && !it.funcaoCodigo.isNullOrBlank() }
            .associate {
                it.canac!!.filter { ch -> ch.isDigit() } to RoleMapper.toCivRoleName(it.funcaoCodigo)
            }

        val reg = page.marcas.orEmpty().trim().uppercase(Locale.US)
        val regNorm = DuplicateDetector.normalizeRegistration(reg)
        val structuredOccurrences = page.ocorrenciasItens.mapNotNull { item ->
            val txt = item.texto?.trim()?.takeIf { it.isNotEmpty() } ?: return@mapNotNull null
            OccurrenceResolver.ParsedOccurrence(
                lineNumber = item.linhaNumero,
                dateIso = item.data,
                text = txt
            )
        }
        val draftLines = mutableListOf<DraftLine>()
        var otherCanacCount = 0

        page.voos.forEachIndexed { idx, line ->
            val picDigits = line.picCanac?.filter { it.isDigit() }.orEmpty()
            val sicDigits = line.sicCanac?.filter { it.isDigit() }.orEmpty()

            val matchesUserCanac = when {
                userCanac.isBlank() -> true
                picDigits.isEmpty() && sicDigits.isEmpty() -> crewRoleByCanac.containsKey(userCanac)
                else -> picDigits == userCanac || sicDigits == userCanac
            }

            if (!matchesUserCanac) {
                otherCanacCount++
            }

            val isoDate = normalizeLogbookDate(line.data)
            val origin = line.origemIcao.orEmpty().trim().uppercase(Locale.US)
            val dest = line.destinoIcao.orEmpty().trim().uppercase(Locale.US)
            val startUtc = FlightTimeCalculator.normalizeClockHhmm(line.partidaUtc)
            val takeoffUtc = FlightTimeCalculator.normalizeClockHhmm(line.decolagemUtc)
            val landingUtc = FlightTimeCalculator.normalizeClockHhmm(line.pousoUtc)
            val cutoffUtc = FlightTimeCalculator.normalizeClockHhmm(line.corteUtc)

            val roleName = if (matchesUserCanac) {
                val inferredCode = line.funcaoCodigo?.takeIf { it.isNotBlank() }
                    ?: if (sicDigits == userCanac && picDigits != userCanac) "O1" else null
                when {
                    inferredCode != null -> RoleMapper.toCivRoleName(inferredCode)
                    crewRoleByCanac[userCanac] != null -> crewRoleByCanac[userCanac]!!
                    else -> "Piloto em Comando"
                }
            } else {
                line.funcaoCodigo?.takeIf { it.isNotBlank() }
                    ?.let { RoleMapper.toCivRoleName(it) }
                    ?: "Piloto em Comando"
            }

            val writtenTotal = FlightTimeCalculator.parseDurationText(line.total)
            val clockTotalMin = FlightTimeCalculator.calculateTotalMinutes(startUtc, cutoffUtc)
            val totalDur = FlightTimeCalculator.combineExactWithWritten(clockTotalMin, writtenTotal)

            val lineNumber = line.linhaNumero ?: (idx + 1)
            val resolvedOccurrence = OccurrenceResolver.resolveForLine(
                lineNumber = lineNumber,
                flightDateIso = isoDate,
                directLineOccurrence = line.ocorrencia,
                structuredOccurrences = structuredOccurrences,
                rawPageOccurrencesText = page.ocorrenciasTexto
            )

            val resolvedPilotCanac = if (matchesUserCanac) {
                userCanac.ifEmpty { picDigits.ifEmpty { sicDigits.ifEmpty { null } } }
            } else {
                picDigits.ifEmpty { sicDigits.ifEmpty { null } }
            }

            val draftRecord = FlightRecord(
                source = FlightSource.LOGBOOK_PHOTO,
                isCivRegistered = false,
                date = isoDate,
                aircraftRegistration = reg,
                aircraftRegistrationNormalized = regNorm,
                aircraftModel = page.modelo.orEmpty().trim().uppercase(Locale.US),
                aircraftManufacturer = page.fabricante?.trim(),
                aircraftSerialNumber = page.numeroSerie?.trim(),
                aircraftCategory = page.categoriaRegistro?.trim(),
                logbookNumber = page.diarioNumero?.trim(),
                logbookPageNumber = page.paginaNumero?.trim(),
                logbookLineNumber = lineNumber,
                natureza = line.natureza?.trim(),
                originIcao = origin,
                destinationIcao = dest,
                engineStartUtc = startUtc,
                takeoffUtc = takeoffUtc,
                landingUtc = landingUtc,
                engineCutoffUtc = cutoffUtc,
                totalDuration = totalDur,
                roleName = roleName,
                pilotCanac = resolvedPilotCanac,
                isOtherCanacFlight = !matchesUserCanac,
                landings = line.pousos ?: 1,
                cycles = line.ciclos,
                fuelTotal = line.combustivelTotal?.trim(),
                pob = line.pob,
                cargo = line.carga?.trim(),
                observations = line.observacao?.trim(),
                occurrencesNote = resolvedOccurrence,
                maintenanceNextType = page.tipoProximaManutencao?.trim(),
                maintenanceNextAtHours = page.horasProximaManutencao,
                maintenanceRemainingHours = progressiveRemaining.getOrNull(idx),
                photoUri = photoUriString
            )

            val geminiAlertNote = line.alertaLeitura?.trim()?.takeIf { it.isNotEmpty() }
            val geminiAlertFields = if (geminiAlertNote != null) {
                LogbookValidationEngine.inferAffectedFieldsFromGeminiAlert(
                    note = geminiAlertNote,
                    explicitKeys = line.camposAlerta
                )
            } else emptySet()

            val writtenTotals = ExtractedWrittenTotals(
                diurno = FlightTimeCalculator.parseDurationText(line.diurno),
                noturno = FlightTimeCalculator.parseDurationText(line.noturno),
                vfr = FlightTimeCalculator.parseDurationText(line.vfr),
                ifrReal = FlightTimeCalculator.parseDurationText(line.ifrReal),
                ifrSobCapota = FlightTimeCalculator.parseDurationText(line.ifrSobCapota),
                total = FlightTimeCalculator.parseDurationText(line.total),
                geminiAlertNote = geminiAlertNote,
                geminiAlertFields = geminiAlertFields
            )

            draftLines.add(
                DraftLine(
                    pageIndex = idx,
                    line = line,
                    lineNumber = lineNumber,
                    draftRecord = draftRecord,
                    writtenTotals = writtenTotals
                )
            )
        }

        // 2. Match 1-to-1 against existing CIV / logbook records
        val matches = DuplicateDetector.matchPhotoFlights(
            candidates = draftLines.map { it.draftRecord },
            existingFlights = existingFlights
        )

        // 3. Enrich NEW lines with DECEA sunrise/sunset + NM; for ENRICH_CIV skip DECEA (CIV fields stay immutable)
        val candidates = draftLines.mapIndexed { i, draftItem ->
            val match = matches[i]
            val baseRecord = draftItem.draftRecord
            val line = draftItem.line

            when (match.action) {
                PhotoMatchAction.ENRICH_CIV -> {
                    val civFlight = match.matchedFlight!!
                    val patch = civFlight.mergeWithIncomingLogbookPatch(baseRecord.toLogbookEnrichmentPatch())
                    val warnings = LogbookValidationEngine.validateAgainstCiv(
                        civFlight = civFlight,
                        patch = patch,
                        writtenTotals = draftItem.writtenTotals
                    )
                    ReviewFlightCandidate(
                        lineNumber = draftItem.lineNumber,
                        record = baseRecord,
                        action = PhotoMatchAction.ENRICH_CIV,
                        matchedCivFlight = civFlight,
                        alternativeCivCandidates = match.alternativeCivCandidates,
                        enrichmentPatch = patch,
                        isDuplicate = false,
                        selectedForImport = true,
                        writtenTotals = draftItem.writtenTotals,
                        validationWarnings = warnings
                    )
                }
                PhotoMatchAction.SKIP_DUPLICATE -> {
                    val completedRecord = buildNewFlightRecordWithDecea(
                        baseRecord = baseRecord,
                        line = line,
                        settings = settings,
                        lookupDecea = false
                    )
                    ReviewFlightCandidate(
                        lineNumber = draftItem.lineNumber,
                        record = completedRecord.first,
                        action = PhotoMatchAction.SKIP_DUPLICATE,
                        matchedCivFlight = match.matchedFlight,
                        alternativeCivCandidates = match.alternativeCivCandidates,
                        enrichmentPatch = baseRecord.toLogbookEnrichmentPatch(),
                        isDuplicate = true,
                        selectedForImport = false,
                        deceaOriginSunriseUtc = completedRecord.second,
                        deceaDestSunsetUtc = completedRecord.third,
                        deceaLookupNote = completedRecord.fourth,
                        writtenTotals = draftItem.writtenTotals,
                        validationWarnings = emptyList()
                    )
                }
                PhotoMatchAction.INSERT_NEW -> {
                    val completedRecord = buildNewFlightRecordWithDecea(
                        baseRecord = baseRecord,
                        line = line,
                        settings = settings,
                        lookupDecea = !baseRecord.isOtherCanacFlight
                    )
                    val warnings = LogbookValidationEngine.validateNewFlight(
                        record = completedRecord.first,
                        calculationBase = settings.calculationBase,
                        deceaOriginSunriseUtc = completedRecord.second,
                        deceaDestSunsetUtc = completedRecord.third,
                        geminiAlertNote = draftItem.writtenTotals.geminiAlertNote,
                        geminiAlertFields = draftItem.writtenTotals.geminiAlertFields
                    )
                    ReviewFlightCandidate(
                        lineNumber = draftItem.lineNumber,
                        record = completedRecord.first,
                        action = PhotoMatchAction.INSERT_NEW,
                        matchedCivFlight = null,
                        alternativeCivCandidates = match.alternativeCivCandidates,
                        enrichmentPatch = baseRecord.toLogbookEnrichmentPatch(),
                        isDuplicate = false,
                        selectedForImport = true,
                        deceaOriginSunriseUtc = completedRecord.second,
                        deceaDestSunsetUtc = completedRecord.third,
                        deceaLookupNote = completedRecord.fourth,
                        writtenTotals = draftItem.writtenTotals,
                        validationWarnings = warnings
                    )
                }
            }
        }

        val detectedVorCheck = buildDetectedVorCheck(page, reg, regNorm)

        return ProcessedLogbookPage(
            pageHeader = page,
            candidates = candidates,
            otherCanacCount = otherCanacCount,
            detectedVorCheck = detectedVorCheck
        )
    }

    private fun buildDetectedVorCheck(
        page: ExtractedLogbookPage,
        reg: String,
        regNorm: String
    ): ReviewVorCheckDraft? {
        if (reg.isBlank()) return null
        val extracted = page.checkVor
        if (extracted != null && (extracted.encontrado || !extracted.data.isNullOrBlank())) {
            val checkDateIso = normalizeLogbookDate(extracted.data)
            val expDateIso = AircraftHealthEvaluator.computeVorExpirationDate(checkDateIso)
            val approved = extracted.aprovadoIfr ?: inferVorApproval(extracted.detalhes ?: page.ocorrenciasTexto)
            return ReviewVorCheckDraft(
                record = VorCheckRecord(
                    aircraftRegistration = reg,
                    aircraftRegistrationNormalized = regNorm,
                    checkDate = checkDateIso,
                    expirationDate = expDateIso,
                    isApprovedForIfr = approved,
                    details = extracted.detalhes?.trim()?.takeIf { it.isNotEmpty() }
                ),
                selectedForSave = true
            )
        }

        // Fallback: check raw occurrence text if Gemini missed populating checkVor block
        val rawOcc = page.ocorrenciasTexto?.trim().orEmpty()
        if (rawOcc.contains("VOR", ignoreCase = true)) {
            val dateIso = OccurrenceResolver.extractDateIso(rawOcc) ?: java.time.LocalDate.now().toString()
            val expDateIso = AircraftHealthEvaluator.computeVorExpirationDate(dateIso)
            return ReviewVorCheckDraft(
                record = VorCheckRecord(
                    aircraftRegistration = reg,
                    aircraftRegistrationNormalized = regNorm,
                    checkDate = dateIso,
                    expirationDate = expDateIso,
                    isApprovedForIfr = inferVorApproval(rawOcc),
                    details = rawOcc
                ),
                selectedForSave = true
            )
        }
        return null
    }

    private fun inferVorApproval(text: String?): Boolean {
        val lower = text?.lowercase(Locale.getDefault()).orEmpty()
        if (lower.contains("reprov") || lower.contains("não aprovad") || lower.contains("nao aprovad") || lower.contains("inoper")) {
            return false
        }
        return true
    }

    private data class BuiltRecord(
        val record: FlightRecord,
        val sunriseUtc: String?,
        val sunsetUtc: String?,
        val note: String?
    ) {
        val first get() = record
        val second get() = sunriseUtc
        val third get() = sunsetUtc
        val fourth get() = note
    }

    private suspend fun buildNewFlightRecordWithDecea(
        baseRecord: FlightRecord,
        line: ExtractedLogbookLine,
        settings: AppSettings,
        lookupDecea: Boolean
    ): BuiltRecord {
        val origin = baseRecord.originIcao
        val dest = baseRecord.destinationIcao
        val isoDate = baseRecord.date
        val startUtc = baseRecord.engineStartUtc
        val takeoffUtc = baseRecord.takeoffUtc
        val landingUtc = baseRecord.landingUtc
        val cutoffUtc = baseRecord.engineCutoffUtc

        val writtenDay = FlightTimeCalculator.parseDurationText(line.diurno)
        val writtenNight = FlightTimeCalculator.parseDurationText(line.noturno)
        val writtenVfr = FlightTimeCalculator.parseDurationText(line.vfr)
        val writtenIfrReal = FlightTimeCalculator.parseDurationText(line.ifrReal)
        val ifrHoodDur = FlightTimeCalculator.parseDurationText(line.ifrSobCapota) ?: DurationValue()

        val origDecea = if (lookupDecea && origin.length >= 3) {
            deceaApiClient.fetchAerodromeData(origin, isoDate, settings.deceaApiKey, settings.deceaApiPass)
        } else null
        val destDecea = if (lookupDecea && dest.length >= 3) {
            if (dest == origin) origDecea
            else deceaApiClient.fetchAerodromeData(dest, isoDate, settings.deceaApiKey, settings.deceaApiPass)
        } else null

        var deceaNote: String? = null
        if (lookupDecea && (origDecea?.sunriseUtc == null || destDecea?.sunsetUtc == null)) {
            deceaNote = "Nascer/pôr do sol indisponível no DECEA para $origin/$dest; revise Diurno/Noturno."
        }

        val navMin = FlightTimeCalculator.calculateNavigationMinutes(origin, dest, takeoffUtc, landingUtc)
        val navDur = navMin?.let { FlightTimeCalculator.calculatedDuration(it) } ?: DurationValue()

        val baseInterval = FlightTimeCalculator.selectBaseInterval(
            settings.calculationBase, startUtc, takeoffUtc, landingUtc, cutoffUtc
        )
        val dayNightSplit = if (baseInterval != null &&
            origDecea?.sunriseUtc != null && destDecea?.sunsetUtc != null
        ) {
            FlightTimeCalculator.calculateDayNightMinutes(
                baseInterval.first,
                baseInterval.second,
                origDecea.sunriseUtc,
                destDecea.sunsetUtc
            )
        } else null

        val finalDayDur = if (dayNightSplit != null) {
            FlightTimeCalculator.combineExactWithWritten(dayNightSplit.first, writtenDay)
        } else {
            writtenDay ?: DurationValue()
        }
        val finalNightDur = if (dayNightSplit != null) {
            FlightTimeCalculator.combineExactWithWritten(dayNightSplit.second, writtenNight)
        } else {
            writtenNight ?: DurationValue()
        }

        val baseMin = baseInterval?.let { FlightTimeCalculator.durationMinutesUtc(it.first, it.second) }
        val hasWrittenVfr = writtenVfr != null &&
            ((writtenVfr.minutes ?: 0) > 0 || (writtenVfr.originalDecimal ?: 0.0) > 0.0)
        val hasWrittenIfr = writtenIfrReal != null &&
            ((writtenIfrReal.minutes ?: 0) > 0 || (writtenIfrReal.originalDecimal ?: 0.0) > 0.0)

        val finalVfrDur: DurationValue
        val finalIfrRealDur: DurationValue
        when {
            hasWrittenVfr && hasWrittenIfr -> {
                finalVfrDur = writtenVfr
                finalIfrRealDur = writtenIfrReal
            }
            hasWrittenVfr && !hasWrittenIfr -> {
                finalVfrDur = FlightTimeCalculator.combineExactWithWritten(baseMin, writtenVfr)
                finalIfrRealDur = FlightTimeCalculator.combineExactWithWritten(if (baseMin != null) 0 else null, writtenIfrReal)
            }
            !hasWrittenVfr && hasWrittenIfr -> {
                finalVfrDur = FlightTimeCalculator.combineExactWithWritten(if (baseMin != null) 0 else null, writtenVfr)
                finalIfrRealDur = FlightTimeCalculator.combineExactWithWritten(baseMin, writtenIfrReal)
            }
            else -> {
                val ruleSplit = if (baseInterval != null) {
                    FlightTimeCalculator.calculateVfrIfrMinutes(
                        baseInterval.first,
                        baseInterval.second,
                        FlightRule.VFR,
                        emptyList()
                    )
                } else null
                finalVfrDur = ruleSplit?.let { FlightTimeCalculator.calculatedDuration(it.first) } ?: DurationValue()
                finalIfrRealDur = ruleSplit?.let { FlightTimeCalculator.calculatedDuration(it.second) } ?: DurationValue()
            }
        }

        val navMiles = if (origin.isNotEmpty() && origin == dest) {
            0.0
        } else if (origDecea?.lat != null && origDecea.lng != null && destDecea?.lat != null && destDecea.lng != null) {
            FlightTimeCalculator.calculateHaversineNm(origDecea.lat, origDecea.lng, destDecea.lat, destDecea.lng)
        } else null

        val completed = baseRecord.copy(
            dayDuration = finalDayDur,
            nightDuration = finalNightDur,
            vfrDuration = finalVfrDur,
            ifrRealDuration = finalIfrRealDur,
            ifrHoodDuration = ifrHoodDur,
            navigationDuration = navDur,
            navigationMiles = navMiles,
            initialRule = if ((finalIfrRealDur.minutes ?: 0) > 0 && (finalVfrDur.minutes ?: 0) == 0) {
                FlightRule.IFR
            } else {
                FlightRule.VFR
            }
        )

        return BuiltRecord(completed, origDecea?.sunriseUtc, destDecea?.sunsetUtc, deceaNote)
    }

    private fun normalizeLogbookDate(raw: String?): String {
        val clean = raw?.trim().orEmpty()
        Regex("^(\\d{4})-(\\d{2})-(\\d{2})$").matchEntire(clean)?.let { return clean }
        Regex("^(\\d{2})/(\\d{2})/(\\d{4})$").matchEntire(clean)?.let { m ->
            val (dd, mm, yyyy) = m.destructured
            return "$yyyy-$mm-$dd"
        }
        Regex("^(\\d{2})/(\\d{2})/(\\d{2})$").matchEntire(clean)?.let { m ->
            val (dd, mm, yy) = m.destructured
            return "20$yy-$mm-$dd"
        }
        return java.time.LocalDate.now().toString()
    }
}
