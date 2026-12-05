package com.flightlogger.app.ui

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.flightlogger.app.BuildConfig
import com.flightlogger.app.FlightLoggerApplication
import com.flightlogger.app.data.alerts.AircraftAlertNotificationHelper
import com.flightlogger.app.data.backup.BackupIntegrity
import com.flightlogger.app.data.backup.BackupScheduler
import com.flightlogger.app.data.remote.DriveAuthState
import com.flightlogger.app.data.remote.DriveBackupFile
import com.flightlogger.app.data.remote.ExtractedLogbookPage
import com.flightlogger.app.data.remote.ProcessedLogbookPage
import com.flightlogger.app.data.remote.ReviewFlightCandidate
import com.flightlogger.app.data.remote.ReviewVorCheckDraft
import com.flightlogger.app.domain.logic.AircraftHealthEvaluator
import com.flightlogger.app.domain.logic.AnacCivXltParser
import com.flightlogger.app.domain.logic.CivReconciliationPlan
import com.flightlogger.app.domain.logic.CivXltReconciler
import com.flightlogger.app.domain.logic.DashboardAggregator
import com.flightlogger.app.domain.logic.DuplicateDetector
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.domain.logic.LogbookValidationEngine
import com.flightlogger.app.domain.logic.PhotoMatchAction
import com.flightlogger.app.domain.model.AircraftHealthStatus
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.DashboardFilter
import com.flightlogger.app.domain.model.DashboardSummary
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.DurationValue
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightRule
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.IfrFilterType
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import com.flightlogger.app.domain.model.PeriodFilterType
import com.flightlogger.app.domain.model.ThemeMode
import com.flightlogger.app.domain.model.VorCheckRecord
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

enum class LogCivFilter {
    ALL,
    PENDING_CIV,
    REGISTERED_CIV,
    MISSING_LOGBOOK,
    OTHER_CANAC
}

sealed class ReviewUiState {
    data object Idle : ReviewUiState()
    data class Analyzing(val message: String) : ReviewUiState()
    data class Error(val message: String) : ReviewUiState()
    data class Ready(
        val pageHeader: ExtractedLogbookPage?,
        val candidates: List<ReviewFlightCandidate>,
        val otherCanacCount: Int,
        val isManualEntry: Boolean,
        val detectedVorCheck: ReviewVorCheckDraft? = null
    ) : ReviewUiState()
}

enum class DrivePendingOperation {
    UPLOAD_BACKUP,
    LIST_BACKUPS
}

data class DeceaPairResult(
    val sunriseUtc: String?,
    val sunsetUtc: String?,
    val navigationMiles: Double?,
    val note: String?
)

class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as FlightLoggerApplication
    private val repository = app.repository
    private val geminiVisionClient = app.geminiVisionClient
    private val deceaApiClient = app.deceaApiClient
    private val pageProcessor = app.logbookPageProcessor
    private val driveManager = app.googleDriveBackupManager
    private val localAutoBackupManager = app.localAutoBackupManager

    val flights: StateFlow<List<FlightRecord>> = repository.flights
    val vorChecks: StateFlow<List<VorCheckRecord>> = repository.vorChecks
    val settings: StateFlow<AppSettings> = repository.settings

    val aircraftHealthStatuses: StateFlow<List<AircraftHealthStatus>> =
        combine(flights, vorChecks, settings) { fList, vList, s ->
            AircraftHealthEvaluator.evaluate(fList, vList, s)
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _dashboardFilter = MutableStateFlow(DashboardFilter())
    val dashboardFilter: StateFlow<DashboardFilter> = _dashboardFilter.asStateFlow()

    val dashboardSummary: StateFlow<DashboardSummary> = combine(flights, _dashboardFilter) { list, filter ->
        DashboardAggregator.aggregate(list, filter)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = DashboardAggregator.aggregate(emptyList(), DashboardFilter())
    )

    private val _logSearchQuery = MutableStateFlow("")
    val logSearchQuery: StateFlow<String> = _logSearchQuery.asStateFlow()

    private val _logCivFilter = MutableStateFlow(LogCivFilter.ALL)
    val logCivFilter: StateFlow<LogCivFilter> = _logCivFilter.asStateFlow()

    private val _reviewState = MutableStateFlow<ReviewUiState>(ReviewUiState.Idle)
    val reviewState: StateFlow<ReviewUiState> = _reviewState.asStateFlow()

    private val _civReconciliationPlan = MutableStateFlow<CivReconciliationPlan?>(null)
    val civReconciliationPlan: StateFlow<CivReconciliationPlan?> = _civReconciliationPlan.asStateFlow()

    private val _snackbarMessage = MutableStateFlow<String?>(null)
    val snackbarMessage: StateFlow<String?> = _snackbarMessage.asStateFlow()

    private val _driveBusy = MutableStateFlow(false)
    val driveBusy: StateFlow<Boolean> = _driveBusy.asStateFlow()

    private val _localBackupBusy = MutableStateFlow(false)
    val localBackupBusy: StateFlow<Boolean> = _localBackupBusy.asStateFlow()

    private val _driveBackups = MutableStateFlow<List<DriveBackupFile>?>(null)
    val driveBackups: StateFlow<List<DriveBackupFile>?> = _driveBackups.asStateFlow()

    private var pendingDriveOperation: DrivePendingOperation? = null
    private var lastDriveAccessToken: String? = null
    private val reviewDeceaJobs = mutableMapOf<Int, Job>()
    private val isoDateRegex = Regex("^\\d{4}-\\d{2}-\\d{2}$")

    private fun cancelReviewDeceaJobs() {
        reviewDeceaJobs.values.forEach { it.cancel() }
        reviewDeceaJobs.clear()
    }

    fun clearSnackbar() {
        _snackbarMessage.value = null
    }

    fun showMessage(msg: String) {
        _snackbarMessage.value = msg
    }

    fun isCanacConfigured(): Boolean = settings.value.canac.isNotBlank()

    // --- Dashboard Filters ---

    fun toggleRoleFilter(role: String) {
        val current = _dashboardFilter.value
        val next = current.selectedRoles.toMutableSet().apply {
            if (!add(role)) remove(role)
        }
        _dashboardFilter.value = current.copy(selectedRoles = next)
    }

    fun toggleModelFilter(model: String) {
        val current = _dashboardFilter.value
        val next = current.selectedModels.toMutableSet().apply {
            if (!add(model)) remove(model)
        }
        _dashboardFilter.value = current.copy(selectedModels = next)
    }

    fun selectRegistrationFilter(registrationNormalized: String?) {
        _dashboardFilter.value = _dashboardFilter.value.copy(selectedRegistrationNormalized = registrationNormalized)
    }

    fun togglePeriodFilter(period: PeriodFilterType) {
        val current = _dashboardFilter.value
        if (!current.canTogglePeriod()) return
        val next = current.periodFilter.toMutableSet().apply {
            if (!add(period)) remove(period)
        }
        _dashboardFilter.value = current.copy(periodFilter = next)
    }

    fun toggleIfrFilter(ifr: IfrFilterType) {
        val current = _dashboardFilter.value
        if (!current.canToggleIfr()) return
        val next = current.ifrFilter.toMutableSet().apply {
            if (!add(ifr)) remove(ifr)
        }
        _dashboardFilter.value = current.copy(ifrFilter = next)
    }

    fun clearDashboardFilters() {
        _dashboardFilter.value = DashboardFilter()
    }

    // --- Log Filters ---

    fun setLogSearchQuery(q: String) {
        _logSearchQuery.value = q
    }

    fun setLogCivFilter(filter: LogCivFilter) {
        _logCivFilter.value = filter
    }

    // --- Photo / Gemini Vision / Manual Review ---

    fun analyzeLogbookPhoto(uri: Uri) {
        val currentSettings = settings.value
        if (currentSettings.canac.isBlank()) {
            _snackbarMessage.value = "Configure seu CANAC antes de registrar voos."
            return
        }
        if (currentSettings.geminiApiKey.isBlank()) {
            _snackbarMessage.value = "Configure sua Gemini API Key nas Configurações antes de analisar fotos do diário."
            return
        }
        cancelReviewDeceaJobs()
        viewModelScope.launch {
            val activeModel = currentSettings.geminiModel.trim().ifEmpty { BuildConfig.DEFAULT_GEMINI_MODEL }
            _reviewState.value = ReviewUiState.Analyzing("Lendo diário de bordo com $activeModel...")
            try {
                val extracted = geminiVisionClient.extractLogbookPage(
                    imageUri = uri,
                    apiKey = currentSettings.geminiApiKey,
                    model = currentSettings.geminiModel
                )
                _reviewState.value = ReviewUiState.Analyzing("Consultando DECEA (nascer/pôr do sol e coordenadas)...")
                val processed: ProcessedLogbookPage = pageProcessor.processExtractedPage(
                    page = extracted,
                    photoUriString = uri.toString(),
                    settings = currentSettings,
                    existingFlights = flights.value
                )
                _reviewState.value = ReviewUiState.Ready(
                    pageHeader = processed.pageHeader,
                    candidates = processed.candidates,
                    otherCanacCount = processed.otherCanacCount,
                    isManualEntry = false,
                    detectedVorCheck = processed.detectedVorCheck
                )
            } catch (e: Exception) {
                _reviewState.value = ReviewUiState.Error(
                    e.localizedMessage ?: "Falha ao analisar a foto do diário de bordo."
                )
            }
        }
    }

    fun startManualEntry() {
        val currentSettings = settings.value
        if (currentSettings.canac.isBlank()) {
            _snackbarMessage.value = "Configure seu CANAC antes de lançar um voo."
            return
        }
        cancelReviewDeceaJobs()
        val emptyRecord = FlightRecord(
            source = FlightSource.MANUAL,
            isCivRegistered = false,
            date = LocalDate.now().toString(),
            aircraftRegistration = "",
            aircraftRegistrationNormalized = "",
            aircraftModel = "",
            originIcao = "",
            destinationIcao = "",
            roleName = "Piloto em Comando",
            pilotCanac = currentSettings.canac,
            landings = 1,
            cycles = 1,
            initialRule = FlightRule.VFR
        )
        _reviewState.value = ReviewUiState.Ready(
            pageHeader = null,
            candidates = listOf(
                ReviewFlightCandidate(
                    lineNumber = 1,
                    record = emptyRecord,
                    isDuplicate = false,
                    selectedForImport = true
                )
            ),
            otherCanacCount = 0,
            isManualEntry = true
        )
    }

    fun updateReviewCandidate(index: Int, updated: ReviewFlightCandidate) {
        val current = _reviewState.value as? ReviewUiState.Ready ?: return
        if (index !in current.candidates.indices) return
        val prev = current.candidates[index]

        var candidateToStore = updated
        var shouldFetchDecea = false
        var fetchDate = ""
        var fetchOrigin = ""
        var fetchDest = ""

        if (updated.action != PhotoMatchAction.ENRICH_CIV) {
            val prevRec = prev.record
            val newRec = updated.record
            val newDate = newRec.date.trim()
            val newOrigin = newRec.originIcao.trim().uppercase()
            val newDest = newRec.destinationIcao.trim().uppercase()

            val localTriggerChanged =
                prevRec.engineStartUtc != newRec.engineStartUtc ||
                    prevRec.takeoffUtc != newRec.takeoffUtc ||
                    prevRec.landingUtc != newRec.landingUtc ||
                    prevRec.engineCutoffUtc != newRec.engineCutoffUtc ||
                    prevRec.originIcao.trim().uppercase() != newOrigin ||
                    prevRec.destinationIcao.trim().uppercase() != newDest ||
                    prevRec.initialRule != newRec.initialRule ||
                    prevRec.ruleTransitions != newRec.ruleTransitions

            val deceaTriggerChanged =
                prevRec.date.trim() != newDate ||
                    prevRec.originIcao.trim().uppercase() != newOrigin ||
                    prevRec.destinationIcao.trim().uppercase() != newDest ||
                    (prevRec.isOtherCanacFlight && !newRec.isOtherCanacFlight)

            val hasWrittenRulesFromPhoto = !current.isManualEntry &&
                (hasPositiveDuration(updated.writtenTotals?.vfr) || hasPositiveDuration(updated.writtenTotals?.ifrReal))

            if (localTriggerChanged) {
                val recalculatedRec = applyLocalRecalculation(
                    record = newRec,
                    sunriseUtc = updated.deceaOriginSunriseUtc,
                    sunsetUtc = updated.deceaDestSunsetUtc,
                    writtenVfr = updated.writtenTotals?.vfr,
                    writtenIfr = updated.writtenTotals?.ifrReal,
                    hasWrittenRulesFromPhoto = hasWrittenRulesFromPhoto
                )
                candidateToStore = candidateToStore.copy(record = recalculatedRec)
            }

            if (newRec.isOtherCanacFlight) {
                reviewDeceaJobs.remove(index)?.cancel()
                candidateToStore = candidateToStore.copy(isFetchingDecea = false)
            } else if (deceaTriggerChanged) {
                reviewDeceaJobs.remove(index)?.cancel()
                if (isoDateRegex.matches(newDate) && newOrigin.length >= 3 && newDest.length >= 3) {
                    shouldFetchDecea = true
                    fetchDate = newDate
                    fetchOrigin = newOrigin
                    fetchDest = newDest
                    candidateToStore = candidateToStore.copy(isFetchingDecea = true)
                } else {
                    candidateToStore = candidateToStore.copy(
                        deceaOriginSunriseUtc = null,
                        deceaDestSunsetUtc = null,
                        deceaLookupNote = null,
                        isFetchingDecea = false
                    )
                }
            }
        }

        val mutable = current.candidates.toMutableList()
        mutable[index] = revalidateCandidate(candidateToStore, current.isManualEntry)
        _reviewState.value = current.copy(candidates = mutable)

        if (shouldFetchDecea) {
            reviewDeceaJobs[index] = viewModelScope.launch {
                delay(450L)
                val decea = fetchDeceaPair(fetchOrigin, fetchDest, fetchDate)
                val latestState = _reviewState.value as? ReviewUiState.Ready ?: return@launch
                val latestCand = latestState.candidates.getOrNull(index) ?: return@launch
                val latestRec = latestCand.record
                if (latestRec.date.trim() != fetchDate ||
                    latestRec.originIcao.trim().uppercase() != fetchOrigin ||
                    latestRec.destinationIcao.trim().uppercase() != fetchDest
                ) {
                    return@launch
                }
                val latestHasWrittenRules = !latestState.isManualEntry &&
                    (hasPositiveDuration(latestCand.writtenTotals?.vfr) || hasPositiveDuration(latestCand.writtenTotals?.ifrReal))
                val updatedWithDeceaRec = applyLocalRecalculation(
                    record = latestRec,
                    sunriseUtc = decea.sunriseUtc,
                    sunsetUtc = decea.sunsetUtc,
                    writtenVfr = latestCand.writtenTotals?.vfr,
                    writtenIfr = latestCand.writtenTotals?.ifrReal,
                    hasWrittenRulesFromPhoto = latestHasWrittenRules
                ).let { rec ->
                    if (decea.navigationMiles != null) rec.copy(navigationMiles = decea.navigationMiles) else rec
                }
                val updatedCand = latestCand.copy(
                    record = updatedWithDeceaRec,
                    deceaOriginSunriseUtc = decea.sunriseUtc,
                    deceaDestSunsetUtc = decea.sunsetUtc,
                    deceaLookupNote = decea.note,
                    isFetchingDecea = false
                )
                val latestMutable = latestState.candidates.toMutableList()
                latestMutable[index] = revalidateCandidate(updatedCand, latestState.isManualEntry)
                _reviewState.value = latestState.copy(candidates = latestMutable)
            }
        }
    }

    private fun revalidateCandidate(
        cand: ReviewFlightCandidate,
        isManualEntry: Boolean
    ): ReviewFlightCandidate {
        if (isManualEntry) return cand.copy(validationWarnings = emptyList())
        val warnings = when (cand.action) {
            PhotoMatchAction.ENRICH_CIV -> {
                val civ = cand.matchedCivFlight
                if (civ != null) {
                    LogbookValidationEngine.validateAgainstCiv(civ, cand.enrichmentPatch, cand.writtenTotals)
                } else emptyList()
            }
            PhotoMatchAction.INSERT_NEW -> {
                LogbookValidationEngine.validateNewFlight(
                    record = cand.record,
                    calculationBase = settings.value.calculationBase,
                    deceaOriginSunriseUtc = cand.deceaOriginSunriseUtc,
                    deceaDestSunsetUtc = cand.deceaDestSunsetUtc,
                    geminiAlertNote = cand.writtenTotals?.geminiAlertNote
                )
            }
            PhotoMatchAction.SKIP_DUPLICATE -> emptyList()
        }
        return cand.copy(validationWarnings = warnings)
    }

    private fun hasPositiveDuration(d: DurationValue?): Boolean =
        d != null && ((d.minutes ?: 0) > 0 || (d.originalDecimal ?: 0.0) > 0.0)

    private fun applyLocalRecalculation(
        record: FlightRecord,
        sunriseUtc: String?,
        sunsetUtc: String?,
        writtenVfr: DurationValue?,
        writtenIfr: DurationValue?,
        hasWrittenRulesFromPhoto: Boolean
    ): FlightRecord {
        val currentSettings = settings.value
        val origin = record.originIcao.trim().uppercase()
        val dest = record.destinationIcao.trim().uppercase()
        val start = FlightTimeCalculator.normalizeClockHhmm(record.engineStartUtc)
        val takeoff = FlightTimeCalculator.normalizeClockHhmm(record.takeoffUtc)
        val landing = FlightTimeCalculator.normalizeClockHhmm(record.landingUtc)
        val cutoff = FlightTimeCalculator.normalizeClockHhmm(record.engineCutoffUtc)

        val totalMin = FlightTimeCalculator.calculateTotalMinutes(start, cutoff)
        val navMin = FlightTimeCalculator.calculateNavigationMinutes(origin, dest, takeoff, landing)
        val baseInterval = FlightTimeCalculator.selectBaseInterval(
            currentSettings.calculationBase,
            start,
            takeoff,
            landing,
            cutoff
        )
        val baseMin = baseInterval?.let { FlightTimeCalculator.durationMinutesUtc(it.first, it.second) }

        val newTotal = if (totalMin != null) {
            FlightTimeCalculator.updateDurationFromClockMinutes(totalMin, record.totalDuration)
        } else {
            record.totalDuration
        }
        val newNav = if (navMin != null) {
            FlightTimeCalculator.calculatedDuration(navMin)
        } else {
            record.navigationDuration
        }
        val newMiles = if (origin.isNotEmpty() && origin == dest) 0.0 else record.navigationMiles

        var newDay = record.dayDuration
        var newNight = record.nightDuration
        if (baseInterval != null && sunriseUtc != null && sunsetUtc != null) {
            val split = FlightTimeCalculator.calculateDayNightMinutes(
                baseInterval.first,
                baseInterval.second,
                sunriseUtc,
                sunsetUtc
            )
            if (split != null) {
                newDay = FlightTimeCalculator.updateDurationFromClockMinutes(split.first, record.dayDuration)
                newNight = FlightTimeCalculator.updateDurationFromClockMinutes(split.second, record.nightDuration)
            }
        }

        var newVfr = record.vfrDuration
        var newIfrReal = record.ifrRealDuration
        if (hasWrittenRulesFromPhoto) {
            val hasVfr = hasPositiveDuration(writtenVfr)
            val hasIfr = hasPositiveDuration(writtenIfr)
            when {
                hasVfr && hasIfr -> {
                    // Mixed flight with both VFR & IFR written on logbook: preserve written values
                }
                hasVfr && !hasIfr && baseMin != null -> {
                    newVfr = FlightTimeCalculator.updateDurationFromClockMinutes(baseMin, record.vfrDuration)
                    newIfrReal = FlightTimeCalculator.updateDurationFromClockMinutes(0, record.ifrRealDuration)
                }
                !hasVfr && hasIfr && baseMin != null -> {
                    newVfr = FlightTimeCalculator.updateDurationFromClockMinutes(0, record.vfrDuration)
                    newIfrReal = FlightTimeCalculator.updateDurationFromClockMinutes(baseMin, record.ifrRealDuration)
                }
            }
        } else if (baseInterval != null) {
            val ruleSplit = FlightTimeCalculator.calculateVfrIfrMinutes(
                baseInterval.first,
                baseInterval.second,
                record.initialRule,
                record.ruleTransitions
            )
            if (ruleSplit != null) {
                newVfr = FlightTimeCalculator.calculatedDuration(ruleSplit.first)
                newIfrReal = FlightTimeCalculator.calculatedDuration(ruleSplit.second)
            }
        }

        return record.copy(
            dayDuration = newDay,
            nightDuration = newNight,
            vfrDuration = newVfr,
            ifrRealDuration = newIfrReal,
            totalDuration = newTotal,
            navigationDuration = newNav,
            navigationMiles = newMiles
        )
    }

    fun recalculateEditedFlightLocally(
        record: FlightRecord,
        sunriseUtc: String?,
        sunsetUtc: String?
    ): FlightRecord {
        val isPhotoWithWrittenRules = record.source == FlightSource.LOGBOOK_PHOTO &&
            (record.vfrDuration.originFormat != DurationOriginFormat.CALCULATED ||
                record.ifrRealDuration.originFormat != DurationOriginFormat.CALCULATED)
        return applyLocalRecalculation(
            record = record,
            sunriseUtc = sunriseUtc,
            sunsetUtc = sunsetUtc,
            writtenVfr = record.vfrDuration,
            writtenIfr = record.ifrRealDuration,
            hasWrittenRulesFromPhoto = isPhotoWithWrittenRules
        )
    }

    suspend fun fetchDeceaPair(
        originIcao: String,
        destinationIcao: String,
        dateIso: String
    ): DeceaPairResult {
        val currentSettings = settings.value
        val origin = originIcao.trim().uppercase()
        val dest = destinationIcao.trim().uppercase()
        val origDecea = if (origin.length >= 3) {
            deceaApiClient.fetchAerodromeData(origin, dateIso, currentSettings.deceaApiKey, currentSettings.deceaApiPass)
        } else null
        val destDecea = if (dest.length >= 3) {
            if (dest == origin) origDecea
            else deceaApiClient.fetchAerodromeData(dest, dateIso, currentSettings.deceaApiKey, currentSettings.deceaApiPass)
        } else null

        val note = if (origin.length >= 3 && dest.length >= 3 && (origDecea?.sunriseUtc == null || destDecea?.sunsetUtc == null)) {
            "DECEA sem nascer/pôr do sol para $origin/$dest; revise Diurno/Noturno manualmente."
        } else null

        val miles = if (origin.isNotEmpty() && origin == dest) {
            0.0
        } else if (origDecea?.lat != null && origDecea.lng != null && destDecea?.lat != null && destDecea.lng != null) {
            FlightTimeCalculator.calculateHaversineNm(origDecea.lat, origDecea.lng, destDecea.lat, destDecea.lng)
        } else null

        return DeceaPairResult(
            sunriseUtc = origDecea?.sunriseUtc,
            sunsetUtc = destDecea?.sunsetUtc,
            navigationMiles = miles,
            note = note
        )
    }

    fun changeReviewCandidateAction(
        index: Int,
        newAction: PhotoMatchAction,
        targetCivFlight: FlightRecord?
    ) {
        val current = _reviewState.value as? ReviewUiState.Ready ?: return
        val cand = current.candidates.getOrNull(index) ?: return
        val updated = when (newAction) {
            PhotoMatchAction.ENRICH_CIV -> {
                val civ = targetCivFlight ?: return
                cand.copy(
                    action = PhotoMatchAction.ENRICH_CIV,
                    matchedCivFlight = civ,
                    enrichmentPatch = civ.mergeWithIncomingLogbookPatch(cand.record.toLogbookEnrichmentPatch()),
                    selectedForImport = true
                )
            }
            PhotoMatchAction.INSERT_NEW -> {
                cand.copy(
                    action = PhotoMatchAction.INSERT_NEW,
                    matchedCivFlight = null,
                    selectedForImport = true
                )
            }
            PhotoMatchAction.SKIP_DUPLICATE -> {
                cand.copy(
                    action = PhotoMatchAction.SKIP_DUPLICATE,
                    selectedForImport = false
                )
            }
        }
        updateReviewCandidate(index, updated)
    }

    fun updateReviewVorCheck(updated: ReviewVorCheckDraft) {
        val current = _reviewState.value as? ReviewUiState.Ready ?: return
        _reviewState.value = current.copy(detectedVorCheck = updated)
    }

    fun saveConfirmedReviewFlights(onDone: () -> Unit) {
        val current = _reviewState.value as? ReviewUiState.Ready ?: return
        val selected = current.candidates.filter { it.selectedForImport }
        val vorDraft = current.detectedVorCheck?.takeIf { it.selectedForSave }
        if (selected.isEmpty() && vorDraft == null) {
            _snackbarMessage.value = "Selecione ao menos um voo ou Check VOR para salvar."
            return
        }
        val toEnrich = selected
            .filter { it.action == PhotoMatchAction.ENRICH_CIV && it.matchedCivFlight != null }
            .map { it.matchedCivFlight!!.id to it.enrichmentPatch }
        val toInsert = selected
            .filter { it.action != PhotoMatchAction.ENRICH_CIV }
            .map { it.record }

        viewModelScope.launch {
            try {
                val (insertedCount, enrichedCount) = if (toInsert.isNotEmpty() || toEnrich.isNotEmpty()) {
                    repository.applyReviewActions(toInsert, toEnrich)
                } else {
                    0 to 0
                }
                if (vorDraft != null) {
                    val expDate = AircraftHealthEvaluator.computeVorExpirationDate(vorDraft.record.checkDate)
                    repository.upsertVorCheck(vorDraft.record.copy(expirationDate = expDate))
                }
                triggerImmediateAircraftAlerts()
                cancelReviewDeceaJobs()
                _reviewState.value = ReviewUiState.Idle
                _snackbarMessage.value = buildList {
                    if (enrichedCount > 0) add("$enrichedCount voo(s) da CIV complementado(s)")
                    if (insertedCount > 0) add("$insertedCount voo(s) novo(s) salvo(s)")
                    if (vorDraft != null) add("Check VOR registrado")
                }.joinToString(" · ").ifEmpty { "Alterações salvas." }
                onDone()
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao salvar voos."
            }
        }
    }

    fun saveManualVorCheck(
        registration: String,
        checkDateIso: String,
        isApprovedForIfr: Boolean,
        details: String?
    ) {
        val cleanReg = registration.trim().uppercase()
        if (cleanReg.isBlank()) {
            _snackbarMessage.value = "Informe a matrícula da aeronave."
            return
        }
        val validDate = runCatching { LocalDate.parse(checkDateIso.trim()).toString() }.getOrNull()
        if (validDate == null) {
            _snackbarMessage.value = "Data do Check VOR inválida (use AAAA-MM-DD)."
            return
        }
        val expDate = AircraftHealthEvaluator.computeVorExpirationDate(validDate)
        viewModelScope.launch {
            repository.upsertVorCheck(
                VorCheckRecord(
                    aircraftRegistration = cleanReg,
                    aircraftRegistrationNormalized = DuplicateDetector.normalizeRegistration(cleanReg),
                    checkDate = validDate,
                    expirationDate = expDate,
                    isApprovedForIfr = isApprovedForIfr,
                    details = details?.trim()?.takeIf { it.isNotEmpty() }
                )
            )
            triggerImmediateAircraftAlerts()
            _snackbarMessage.value = "Check VOR de $cleanReg salvo (vence em $expDate)."
        }
    }

    fun toggleMuteAircraft(regNormalized: String) {
        viewModelScope.launch {
            repository.toggleMuteAircraft(regNormalized)
        }
    }

    private fun triggerImmediateAircraftAlerts() {
        val statuses = AircraftHealthEvaluator.evaluate(
            flights = repository.flights.value,
            vorChecks = repository.vorChecks.value,
            settings = repository.settings.value
        )
        val alerts = AircraftHealthEvaluator.buildAlertItems(statuses)
        if (alerts.isNotEmpty()) {
            AircraftAlertNotificationHelper.notifyAlerts(app, alerts)
        }
    }

    fun enrichExistingCivFlight(
        flightId: Long,
        patch: LogbookEnrichmentPatch,
        onSuccess: () -> Unit = {}
    ) {
        viewModelScope.launch {
            try {
                repository.enrichCivFlightLogbookFields(flightId, patch)
                triggerImmediateAircraftAlerts()
                _snackbarMessage.value = "Dados do diário atualizados (campos da CIV mantidos intactos)."
                onSuccess()
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao complementar dados do diário."
            }
        }
    }

    fun dismissReview() {
        cancelReviewDeceaJobs()
        _reviewState.value = ReviewUiState.Idle
    }

    // --- Existing Flight Operations ---

    fun updateExistingFlight(record: FlightRecord, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                repository.updateFlight(record)
                _snackbarMessage.value = "Voo atualizado."
                onSuccess()
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao atualizar voo."
            }
        }
    }

    fun deleteExistingFlight(id: Long, onSuccess: () -> Unit = {}) {
        viewModelScope.launch {
            try {
                repository.deleteFlight(id)
                _snackbarMessage.value = "Voo removido."
                onSuccess()
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao excluir voo."
            }
        }
    }

    fun markAsCivRegistered(id: Long) {
        viewModelScope.launch {
            try {
                repository.markAsCivRegistered(id)
                _snackbarMessage.value = "Voo marcado como CADASTRADO na CIV (somente leitura)."
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao marcar na CIV."
            }
        }
    }

    // --- XLT Import & CIV Reconciliation ---

    fun importCivXltUri(uri: Uri) {
        if (!isCanacConfigured()) {
            _snackbarMessage.value = "Configure seu CANAC antes de importar o arquivo da CIV."
            return
        }
        viewModelScope.launch {
            try {
                val bytes = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                        ?: throw IllegalStateException("Não foi possível ler o arquivo selecionado.")
                }
                val parsed = withContext(Dispatchers.Default) { AnacCivXltParser.parse(bytes) }
                if (parsed.records.isEmpty() && parsed.excludedRecords.isEmpty()) {
                    _snackbarMessage.value = "Nenhum lançamento encontrado no arquivo XLT."
                    return@launch
                }
                val plan = withContext(Dispatchers.Default) {
                    CivXltReconciler.reconcile(parsed, repository.flights.value)
                }
                if (!plan.requiresReview) {
                    val result = repository.applyCivReconciliation(
                        deleteIds = emptyList(),
                        updateMergedRecords = emptyList(),
                        insertRecords = plan.brandNewCivFlights
                    )
                    if (result.insertedCount > 0) {
                        triggerImmediateAircraftAlerts()
                    }
                    _snackbarMessage.value =
                        "CIV importada: ${result.insertedCount} novo(s), ${plan.alreadyUpToDateCount} já atualizado(s), ${plan.ignoredByStatusCount} ignorado(s)."
                } else {
                    _civReconciliationPlan.value = plan
                }
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao importar arquivo XLT."
            }
        }
    }

    fun toggleCivDeletion(index: Int, selected: Boolean) {
        val current = _civReconciliationPlan.value ?: return
        if (index !in current.deletions.indices) return
        val mutable = current.deletions.toMutableList()
        mutable[index] = mutable[index].copy(selectedForDeletion = selected)
        _civReconciliationPlan.value = current.copy(deletions = mutable)
    }

    fun toggleCivMergeImport(index: Int, selected: Boolean) {
        val current = _civReconciliationPlan.value ?: return
        if (index !in current.mergesWithLocalFlights.indices) return
        val mutable = current.mergesWithLocalFlights.toMutableList()
        mutable[index] = mutable[index].copy(selectedForImport = selected)
        _civReconciliationPlan.value = current.copy(mergesWithLocalFlights = mutable)
    }

    fun toggleCivMergeLinkMode(index: Int, mergeWithLocal: Boolean) {
        val current = _civReconciliationPlan.value ?: return
        if (index !in current.mergesWithLocalFlights.indices) return
        val mutable = current.mergesWithLocalFlights.toMutableList()
        mutable[index] = mutable[index].copy(selectedToMerge = mergeWithLocal)
        _civReconciliationPlan.value = current.copy(mergesWithLocalFlights = mutable)
    }

    fun dismissCivReconciliation() {
        _civReconciliationPlan.value = null
    }

    fun confirmCivReconciliation(onDone: () -> Unit = {}) {
        val plan = _civReconciliationPlan.value ?: return
        val deleteIds = plan.deletions.filter { it.selectedForDeletion }.map { it.existingFlight.id }
        val updateMergedRecords = mutableListOf<FlightRecord>()
        val insertRecords = mutableListOf<FlightRecord>()

        for (merge in plan.mergesWithLocalFlights.filter { it.selectedForImport }) {
            when {
                !merge.fromDeletedCivTransfer && merge.selectedToMerge -> updateMergedRecords.add(merge.mergedRecord)
                merge.fromDeletedCivTransfer && merge.selectedToMerge -> insertRecords.add(merge.mergedRecord)
                else -> insertRecords.add(merge.xltFlight)
            }
        }
        insertRecords.addAll(plan.brandNewCivFlights)

        viewModelScope.launch {
            try {
                val res = repository.applyCivReconciliation(
                    deleteIds = deleteIds,
                    updateMergedRecords = updateMergedRecords,
                    insertRecords = insertRecords
                )
                _civReconciliationPlan.value = null
                triggerImmediateAircraftAlerts()
                _snackbarMessage.value = buildList {
                    if (res.deletedCount > 0) add("${res.deletedCount} excluído(s) da CIV")
                    if (res.mergedCount > 0) add("${res.mergedCount} vinculado(s) ao diário")
                    if (res.insertedCount > 0) add("${res.insertedCount} novo(s) importado(s)")
                }.joinToString(" · ").ifEmpty { "Nenhuma alteração aplicada." }
                onDone()
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao aplicar reconciliação da CIV."
            }
        }
    }

    fun deleteCivImports() {
        viewModelScope.launch {
            try {
                val removed = repository.deleteAllCivImports()
                _snackbarMessage.value = "$removed lançamento(s) da importação XLT excluído(s). Voos de foto/manuais foram mantidos."
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao excluir importação da CIV."
            }
        }
    }

    // --- Settings & Local JSON Backup ---

    fun saveSettings(newSettings: AppSettings) {
        viewModelScope.launch {
            repository.saveSettings(newSettings)
            BackupScheduler.syncSchedule(app, repository.settings.value)
            _snackbarMessage.value = "Configurações salvas."
        }
    }

    fun setThemeMode(themeMode: ThemeMode) {
        viewModelScope.launch {
            repository.updateThemeMode(themeMode)
        }
    }

    fun setLocalBackupFolder(uri: Uri, displayName: String) {
        viewModelScope.launch {
            val updated = settings.value.copy(
                localBackupFolderUri = uri.toString(),
                localBackupFolderDisplayName = displayName
            )
            repository.saveSettings(updated)
            _snackbarMessage.value = "Pasta de backup local definida: $displayName"
        }
    }

    fun runLocalBackupNow() {
        viewModelScope.launch {
            _localBackupBusy.value = true
            val nowFormatted = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
            try {
                val currentSettings = settings.value
                val currentHash = BackupIntegrity.computeContentHash(flights.value, currentSettings)
                val json = repository.exportBackupJson()
                val res = localAutoBackupManager.writeBackupAtomically(json, currentSettings.localBackupFolderUri)
                repository.updateBackupMetadata(
                    localAt = nowFormatted,
                    localHash = currentHash,
                    localStatus = "Sucesso"
                )
                _snackbarMessage.value = "Backup local salvo com integridade verificada: ${res.fileName}"
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Erro ao salvar backup local."
                repository.updateBackupMetadata(
                    localAt = nowFormatted,
                    localStatus = "Erro: ${msg.take(120)}"
                )
                _snackbarMessage.value = msg
            } finally {
                _localBackupBusy.value = false
            }
        }
    }

    fun restoreLatestLocalBackup() {
        viewModelScope.launch {
            _localBackupBusy.value = true
            try {
                val json = localAutoBackupManager.readLatestLocalBackup(settings.value.localBackupFolderUri)
                    ?: throw IllegalStateException("Nenhum backup local automático encontrado ainda.")
                val count = repository.restoreBackupJson(json)
                BackupScheduler.syncSchedule(app, repository.settings.value)
                _snackbarMessage.value = "Backup local restaurado: $count voo(s) carregado(s)."
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao restaurar backup local."
            } finally {
                _localBackupBusy.value = false
            }
        }
    }

    fun exportBackupToUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val json = repository.exportBackupJson()
                withContext(Dispatchers.IO) {
                    app.contentResolver.openOutputStream(uri)?.use { out ->
                        out.write(json.toByteArray(Charsets.UTF_8))
                    } ?: throw IllegalStateException("Não foi possível gravar o arquivo de backup.")
                }
                _snackbarMessage.value = "Backup local JSON salvo com sucesso."
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao exportar backup."
            }
        }
    }

    fun restoreBackupFromUri(uri: Uri) {
        viewModelScope.launch {
            try {
                val json = withContext(Dispatchers.IO) {
                    app.contentResolver.openInputStream(uri)?.use { it.bufferedReader().readText() }
                        ?: throw IllegalStateException("Não foi possível ler o arquivo de backup.")
                }
                val count = repository.restoreBackupJson(json)
                _snackbarMessage.value = "Backup restaurado: $count voo(s) carregado(s)."
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao restaurar backup JSON."
            }
        }
    }

    // --- Google Drive Backup ---

    fun startDriveBackupUpload(onNeedsConsent: (android.app.PendingIntent) -> Unit) {
        pendingDriveOperation = DrivePendingOperation.UPLOAD_BACKUP
        authorizeAndRunDriveOperation(onNeedsConsent)
    }

    fun startDriveBackupList(onNeedsConsent: (android.app.PendingIntent) -> Unit) {
        pendingDriveOperation = DrivePendingOperation.LIST_BACKUPS
        authorizeAndRunDriveOperation(onNeedsConsent)
    }

    private fun authorizeAndRunDriveOperation(onNeedsConsent: (android.app.PendingIntent) -> Unit) {
        viewModelScope.launch {
            _driveBusy.value = true
            when (val auth = driveManager.requestDriveAuthorization()) {
                is DriveAuthState.Authorized -> {
                    executeDriveOperation(auth.accessToken, auth.email)
                }
                is DriveAuthState.NeedsConsent -> {
                    _driveBusy.value = false
                    onNeedsConsent(auth.pendingIntent)
                }
                is DriveAuthState.Error -> {
                    _driveBusy.value = false
                    _snackbarMessage.value = auth.message
                }
            }
        }
    }

    fun handleDriveConsentIntent(data: Intent?) {
        viewModelScope.launch {
            _driveBusy.value = true
            when (val auth = driveManager.handleConsentResult(data)) {
                is DriveAuthState.Authorized -> {
                    executeDriveOperation(auth.accessToken, auth.email)
                }
                is DriveAuthState.NeedsConsent -> {
                    _driveBusy.value = false
                    _snackbarMessage.value = "Autorização Google Drive cancelada."
                }
                is DriveAuthState.Error -> {
                    _driveBusy.value = false
                    _snackbarMessage.value = auth.message
                }
            }
        }
    }

    private suspend fun executeDriveOperation(accessToken: String, email: String?) {
        lastDriveAccessToken = accessToken
        if (!email.isNullOrBlank() && settings.value.googleAccountEmail != email) {
            repository.saveSettings(settings.value.copy(googleAccountEmail = email))
        }
        val nowFormatted = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
        try {
            when (pendingDriveOperation) {
                DrivePendingOperation.UPLOAD_BACKUP -> {
                    val currentHash = BackupIntegrity.computeContentHash(flights.value, settings.value)
                    val json = repository.exportBackupJson()
                    val uploaded = driveManager.uploadBackupAtomically(accessToken, json)
                    repository.updateBackupMetadata(
                        driveAt = nowFormatted,
                        driveHash = currentHash,
                        driveStatus = "Sucesso"
                    )
                    _snackbarMessage.value = "Backup atômico enviado ao Google Drive: ${uploaded.name}"
                }
                DrivePendingOperation.LIST_BACKUPS -> {
                    val list = driveManager.listBackups(accessToken)
                    _driveBackups.value = list
                    if (list.isEmpty()) {
                        _snackbarMessage.value = "Nenhum backup do Flight Logger encontrado no Google Drive."
                    }
                }
                null -> Unit
            }
        } catch (e: Exception) {
            val msg = e.localizedMessage ?: "Erro na operação com o Google Drive."
            if (pendingDriveOperation == DrivePendingOperation.UPLOAD_BACKUP) {
                repository.updateBackupMetadata(
                    driveAt = nowFormatted,
                    driveStatus = "Erro: ${msg.take(120)}"
                )
            }
            _snackbarMessage.value = msg
        } finally {
            _driveBusy.value = false
            pendingDriveOperation = null
        }
    }

    fun restoreFromDriveBackup(file: DriveBackupFile) {
        val token = lastDriveAccessToken
        if (token.isNullOrBlank()) {
            _snackbarMessage.value = "Sessão Google Drive expirada. Liste os backups novamente."
            return
        }
        viewModelScope.launch {
            _driveBusy.value = true
            try {
                val json = driveManager.downloadBackup(token, file.id)
                val count = repository.restoreBackupJson(json)
                _driveBackups.value = null
                _snackbarMessage.value = "Restaurado do Google Drive (${file.name}): $count voo(s)."
            } catch (e: Exception) {
                _snackbarMessage.value = e.localizedMessage ?: "Erro ao restaurar backup do Drive."
            } finally {
                _driveBusy.value = false
            }
        }
    }

    fun dismissDriveBackupsDialog() {
        _driveBackups.value = null
    }
}
