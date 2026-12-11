package com.flightlogger.app.ui.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flightlogger.app.data.remote.ReviewFlightCandidate
import com.flightlogger.app.data.remote.ReviewVorCheckDraft
import com.flightlogger.app.domain.logic.AircraftHealthEvaluator
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.domain.logic.PhotoFieldDiff
import com.flightlogger.app.domain.logic.PhotoFieldDiffKind
import com.flightlogger.app.domain.logic.PhotoMatchAction
import com.flightlogger.app.domain.logic.ReviewField
import com.flightlogger.app.domain.logic.ValidationWarning
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import com.flightlogger.app.ui.ReviewUiState
import com.flightlogger.app.ui.components.DualDurationTextField
import com.flightlogger.app.ui.components.FlightTextField
import com.flightlogger.app.ui.components.FormSectionLabel
import com.flightlogger.app.ui.components.InfoLine
import com.flightlogger.app.ui.components.RoleDropdownField
import com.flightlogger.app.ui.components.RuleTransitionsEditor
import com.flightlogger.app.ui.components.StatusPill
import com.flightlogger.app.ui.components.ToggleableDurationChip
import com.flightlogger.app.ui.components.UtcClockTimeTextField
import com.flightlogger.app.ui.theme.LocalFlightColors
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlightReviewScreen(
    state: ReviewUiState,
    onBack: () -> Unit,
    onUpdateCandidate: (Int, ReviewFlightCandidate) -> Unit,
    onUpdateVorCheck: (ReviewVorCheckDraft) -> Unit,
    onChangeCandidateAction: (Int, PhotoMatchAction, FlightRecord?) -> Unit,
    onSaveSelected: () -> Unit
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Confirmar Lançamento") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Fechar")
                    }
                }
            )
        },
        floatingActionButton = {
            if (state is ReviewUiState.Ready && (state.candidates.isNotEmpty() || state.detectedVorCheck != null)) {
                val selectedCount = remember(state.candidates) {
                    state.candidates.count { it.selectedForImport }
                }
                val vorSelected = state.detectedVorCheck?.selectedForSave == true
                val canSave = selectedCount > 0 || vorSelected
                FloatingActionButton(
                    onClick = { if (canSave) onSaveSelected() },
                    containerColor = if (canSave) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant,
                    contentColor = if (canSave) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant
                ) {
                    Icon(Icons.Default.Check, contentDescription = "Confirmar lançamento")
                }
            }
        }
    ) { innerPadding ->
        when (state) {
            is ReviewUiState.Idle -> {
                Box(modifier = Modifier.fillMaxSize().padding(innerPadding))
            }
            is ReviewUiState.Analyzing -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(32.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    CircularProgressIndicator()
                    Spacer(modifier = Modifier.height(16.dp))
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Medium,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
            is ReviewUiState.Error -> {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Default.Warning,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(44.dp)
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    Text(
                        text = "Erro ao processar página do diário",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = state.message,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        textAlign = TextAlign.Center
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Button(onClick = onBack) {
                        Text("Voltar")
                    }
                }
            }
            is ReviewUiState.Ready -> {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    state.pageHeader?.let { header ->
                        item {
                            Card(
                                colors = CardDefaults.cardColors(
                                    containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.5f)
                                ),
                                shape = RoundedCornerShape(16.dp),
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(14.dp)) {
                                    Text(
                                        text = "Resumo da Página (Gemini Vision)",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(6.dp))
                                    InfoLine(
                                        "Aeronave",
                                        "${header.marcas ?: "-"} · ${header.modelo ?: "-"} (N/S ${header.numeroSerie ?: "-"})"
                                    )
                                    InfoLine(
                                        "Diário / Página",
                                        "${header.diarioNumero ?: "-"} · Pág. ${header.paginaNumero ?: "-"}"
                                    )
                                    header.horasCelulaAnterior?.let {
                                        InfoLine("Célula Anterior", String.format(Locale.US, "%.1f H", it))
                                    }
                                    header.horasProximaManutencao?.let {
                                        InfoLine(
                                            "Próx. Manutenção (${header.tipoProximaManutencao ?: "-"})",
                                            String.format(Locale.US, "%.1f H", it)
                                        )
                                    }
                                    if (state.otherCanacCount > 0) {
                                        InfoLine(
                                            "Outro CANAC",
                                            "${state.otherCanacCount} linha(s) (fora das suas horas)"
                                        )
                                    }
                                    if (state.hiddenDuplicateCount > 0) {
                                        InfoLine(
                                            "Já no log (sem alterações)",
                                            "${state.hiddenDuplicateCount} linha(s) oculta(s)"
                                        )
                                    }
                                    header.ocorrenciasAplicadas?.takeIf { it.isNotBlank() }?.let {
                                        Spacer(modifier = Modifier.height(4.dp))
                                        Text(
                                            text = "Correção aplicada de Ocorrência(s): $it",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.secondary,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                    val linesWithWarnings = remember(state.candidates) {
                                        state.candidates.count { it.validationWarnings.isNotEmpty() }
                                    }
                                    if (linesWithWarnings > 0) {
                                        Spacer(modifier = Modifier.height(6.dp))
                                        Text(
                                            text = "⚠ $linesWithWarnings linha(s) com divergência de horários/totais — revise os avisos abaixo antes de confirmar.",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.error,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                            }
                        }
                    }

                    state.detectedVorCheck?.let { vorDraft ->
                        item {
                            VorCheckReviewCard(
                                draft = vorDraft,
                                onUpdate = onUpdateVorCheck
                            )
                        }
                    }

                    if (state.candidates.isEmpty() && state.detectedVorCheck == null) {
                        item {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(modifier = Modifier.padding(16.dp)) {
                                    Text(
                                        text = if (state.hiddenDuplicateCount > 0) {
                                            "Todos os voos desta foto já estão no log."
                                        } else {
                                            "Nenhum voo encontrado nesta foto."
                                        },
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = if (state.hiddenDuplicateCount > 0) {
                                            "${state.hiddenDuplicateCount} linha(s) identificada(s), todas já cadastradas sem campos diferentes ou complementares."
                                        } else {
                                            "Verifique se a página do diário de bordo está legível e bem enquadrada."
                                        },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    } else {
                        itemsIndexed(
                            items = state.candidates,
                            key = { index, cand -> "${cand.lineNumber}_$index" }
                        ) { index, candidate ->
                            if (candidate.action == PhotoMatchAction.ENRICH_CIV && candidate.matchedCivFlight != null) {
                                EnrichCivCandidateCard(
                                    candidate = candidate,
                                    onUpdate = { onUpdateCandidate(index, it) },
                                    onSelectDifferentCiv = { civFlight ->
                                        onChangeCandidateAction(index, PhotoMatchAction.ENRICH_CIV, civFlight)
                                    },
                                    onSwitchToNewFlight = {
                                        onChangeCandidateAction(index, PhotoMatchAction.INSERT_NEW, null)
                                    }
                                )
                            } else {
                                NewFlightCandidateCard(
                                    candidate = candidate,
                                    isManual = state.isManualEntry,
                                    onUpdate = { onUpdateCandidate(index, it) },
                                    onLinkToCiv = { civFlight ->
                                        onChangeCandidateAction(index, PhotoMatchAction.ENRICH_CIV, civFlight)
                                    },
                                    onSwitchToNewFlight = {
                                        onChangeCandidateAction(index, PhotoMatchAction.INSERT_NEW, null)
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VorCheckReviewCard(
    draft: ReviewVorCheckDraft,
    onUpdate: (ReviewVorCheckDraft) -> Unit
) {
    val rec = draft.record
    val flightColors = LocalFlightColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Checkbox(
                        checked = draft.selectedForSave,
                        onCheckedChange = { checked -> onUpdate(draft.copy(selectedForSave = checked)) }
                    )
                    Text(
                        text = "Check VOR Detectado",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusPill(
                    text = if (rec.isApprovedForIfr) "Aprovado IFR" else "Reprovado IFR",
                    containerColor = if (rec.isApprovedForIfr) flightColors.successContainer else flightColors.warningContainer,
                    contentColor = if (rec.isApprovedForIfr) flightColors.onSuccessContainer else flightColors.onWarningContainer
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = rec.aircraftRegistration,
                    onValueChange = { v -> onUpdate(draft.copy(record = rec.copy(aircraftRegistration = v.uppercase()))) },
                    label = "Matrícula",
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = rec.checkDate,
                    onValueChange = { v ->
                        val exp = runCatching { AircraftHealthEvaluator.computeVorExpirationDate(v) }
                            .getOrDefault(rec.expirationDate)
                        onUpdate(draft.copy(record = rec.copy(checkDate = v, expirationDate = exp)))
                    },
                    label = "Data do teste",
                    placeholder = "AAAA-MM-DD",
                    modifier = Modifier.weight(1.2f)
                )
            }

            Text(
                text = "Vencimento (30 dias RBAC 91.171): ${FlightTimeCalculator.formatIsoDateBr(rec.expirationDate)}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
                fontWeight = FontWeight.Medium
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "Equipamento aprovado para operação IFR",
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Switch(
                    checked = rec.isApprovedForIfr,
                    onCheckedChange = { approved ->
                        onUpdate(draft.copy(record = rec.copy(isApprovedForIfr = approved)))
                    }
                )
            }

            FlightTextField(
                value = rec.details.orEmpty(),
                onValueChange = { v -> onUpdate(draft.copy(record = rec.copy(details = v))) },
                label = "Detalhes",
                placeholder = "Estação, frequência, radial, erro",
                singleLine = false,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EnrichCivCandidateCard(
    candidate: ReviewFlightCandidate,
    onUpdate: (ReviewFlightCandidate) -> Unit,
    onSelectDifferentCiv: (FlightRecord) -> Unit,
    onSwitchToNewFlight: () -> Unit
) {
    val civ = candidate.matchedCivFlight!!
    val patch = candidate.enrichmentPatch
    val flightColors = LocalFlightColors.current
    val conflictFields = remember(candidate.validationWarnings) {
        candidate.validationWarnings.flatMap { it.affectedFields }.toSet()
    }
    var showCivChooser by remember { mutableStateOf(false) }

    var pobText by remember(patch.pob) { mutableStateOf(patch.pob?.toString().orEmpty()) }
    var cyclesText by remember(patch.cycles) { mutableStateOf(patch.cycles?.toString().orEmpty()) }
    var lineNumText by remember(patch.logbookLineNumber) {
        mutableStateOf(patch.logbookLineNumber?.toString().orEmpty())
    }
    var maintNextAtText by remember(patch.maintenanceNextAtHours) {
        mutableStateOf(patch.maintenanceNextAtHours?.let { String.format(Locale.US, "%.1f", it) }.orEmpty())
    }
    var maintRemText by remember(patch.maintenanceRemainingHours) {
        mutableStateOf(patch.maintenanceRemainingHours?.let { String.format(Locale.US, "%.1f", it) }.orEmpty())
    }

    fun updatePatch(transform: (LogbookEnrichmentPatch) -> LogbookEnrichmentPatch) {
        onUpdate(candidate.copy(enrichmentPatch = transform(patch)))
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Checkbox(
                    checked = candidate.selectedForImport,
                    onCheckedChange = { checked -> onUpdate(candidate.copy(selectedForImport = checked)) }
                )
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Linha ${candidate.lineNumber} · ${civ.originIcao} → ${civ.destinationIcao}",
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.Bold
                    )
                    val hasDifferentFields = candidate.fieldDiffs.any { it.kind == PhotoFieldDiffKind.DIFFERENT }
                    StatusPill(
                        text = if (hasDifferentFields) "Atualizar CIV" else "Complementar CIV",
                        containerColor = if (hasDifferentFields) flightColors.warningContainer else MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = if (hasDifferentFields) flightColors.onWarningContainer else MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }

            // Read-only locked CIV reference card
            Card(
                colors = CardDefaults.cardColors(containerColor = flightColors.successContainer),
                shape = RoundedCornerShape(12.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            Icons.Default.Lock,
                            contentDescription = null,
                            tint = flightColors.onSuccessContainer,
                            modifier = Modifier.size(14.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Voo da CIV vinculado (inalterado)",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Bold,
                            color = flightColors.onSuccessContainer
                        )
                    }
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = "${FlightTimeCalculator.formatIsoDateBr(civ.date)} · ${civ.aircraftRegistration} (${civ.aircraftModel}) · ${civ.originIcao} → ${civ.destinationIcao} · Total ${FlightTimeCalculator.formatMinutesToHhmm(civ.effectiveTotalMinutes())} · ${civ.roleName}",
                        style = MaterialTheme.typography.bodySmall,
                        color = flightColors.onSuccessContainer
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (candidate.alternativeCivCandidates.size > 1) {
                    Box {
                        TextButton(onClick = { showCivChooser = true }) {
                            Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Trocar voo da CIV")
                        }
                        DropdownMenu(
                            expanded = showCivChooser,
                            onDismissRequest = { showCivChooser = false }
                        ) {
                            candidate.alternativeCivCandidates.forEach { alt ->
                                val statusTag = if (alt.hasMissingLogbookData()) "sem diário" else "com diário"
                                DropdownMenuItem(
                                    text = {
                                        Text(
                                            "${FlightTimeCalculator.formatIsoDateBr(alt.date)} · ${alt.originIcao}→${alt.destinationIcao} · ${FlightTimeCalculator.formatMinutesToHhmm(alt.effectiveTotalMinutes())} ($statusTag)"
                                        )
                                    },
                                    onClick = {
                                        showCivChooser = false
                                        onSelectDifferentCiv(alt)
                                    }
                                )
                            }
                        }
                    }
                } else {
                    Spacer(modifier = Modifier.width(1.dp))
                }
                TextButton(onClick = onSwitchToNewFlight) {
                    Text("Inserir como novo voo")
                }
            }

            ValidationWarningsBanner(
                warnings = candidate.validationWarnings,
                okMessage = if (!patch.engineStartUtc.isNullOrBlank() && !patch.engineCutoffUtc.isNullOrBlank()) {
                    "Horários e totais conferem com a CIV"
                } else null
            )

            if ((!civ.hasMissingLogbookData() || candidate.fieldDiffs.any { it.kind == PhotoFieldDiffKind.DIFFERENT }) &&
                candidate.fieldDiffs.isNotEmpty()
            ) {
                FieldDiffsBanner(diffs = candidate.fieldDiffs)
            }

            Text(
                text = "Apenas campos faltantes do Diário de Bordo:",
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            FormSectionLabel("Horários (UTC)")

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UtcClockTimeTextField(
                    value = patch.engineStartUtc.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(engineStartUtc = v) } },
                    label = "Acionamento",
                    isError = ReviewField.ENGINE_START_UTC in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                UtcClockTimeTextField(
                    value = patch.takeoffUtc.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(takeoffUtc = v) } },
                    label = "Decolagem",
                    isError = ReviewField.TAKEOFF_UTC in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UtcClockTimeTextField(
                    value = patch.landingUtc.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(landingUtc = v) } },
                    label = "Pouso",
                    isError = ReviewField.LANDING_UTC in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                UtcClockTimeTextField(
                    value = patch.engineCutoffUtc.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(engineCutoffUtc = v) } },
                    label = "Corte",
                    isError = ReviewField.ENGINE_CUTOFF_UTC in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            FormSectionLabel("Operação e Diário")

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = patch.fuelTotal.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(fuelTotal = v) } },
                    label = "Combustível",
                    isError = ReviewField.FUEL_TOTAL in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = patch.cargo.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(cargo = v) } },
                    label = "Carga",
                    isError = ReviewField.CARGO in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = pobText,
                    onValueChange = { v ->
                        pobText = v
                        updatePatch { it.copy(pob = v.toIntOrNull()) }
                    },
                    label = "POB",
                    isError = ReviewField.POB in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = cyclesText,
                    onValueChange = { v ->
                        cyclesText = v
                        updatePatch { it.copy(cycles = v.toIntOrNull()) }
                    },
                    label = "Ciclos",
                    isError = ReviewField.CYCLES in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = patch.natureza.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(natureza = v) } },
                    label = "Natureza",
                    isError = ReviewField.NATUREZA in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = patch.logbookNumber.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(logbookNumber = v) } },
                    label = "Diário Nº",
                    isError = ReviewField.LOGBOOK_NUMBER in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = patch.logbookPageNumber.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(logbookPageNumber = v) } },
                    label = "Página",
                    isError = ReviewField.LOGBOOK_PAGE in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = lineNumText,
                    onValueChange = { v ->
                        val digits = v.filter { it.isDigit() }
                        lineNumText = digits
                        updatePatch { it.copy(logbookLineNumber = digits.toIntOrNull()) }
                    },
                    label = "Linha",
                    isError = ReviewField.LOGBOOK_LINE in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            FormSectionLabel("Manutenção")

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = patch.maintenanceNextType.orEmpty(),
                    onValueChange = { v -> updatePatch { it.copy(maintenanceNextType = v) } },
                    label = "Próx. Manut.",
                    isError = ReviewField.MAINTENANCE_NEXT_TYPE in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = maintNextAtText,
                    onValueChange = { v ->
                        maintNextAtText = v
                        updatePatch { it.copy(maintenanceNextAtHours = v.replace(",", ".").toDoubleOrNull()) }
                    },
                    label = "Célula Próx. (H)",
                    isError = ReviewField.MAINTENANCE_NEXT_AT in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            FlightTextField(
                value = maintRemText,
                onValueChange = { v ->
                    maintRemText = v
                    updatePatch { it.copy(maintenanceRemainingHours = v.replace(",", ".").toDoubleOrNull()) }
                },
                label = "Manut. Disponível (H)",
                isError = ReviewField.MAINTENANCE_REMAINING in conflictFields,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.fillMaxWidth()
            )

            FlightTextField(
                value = patch.occurrencesNote.orEmpty(),
                onValueChange = { v -> updatePatch { it.copy(occurrencesNote = v) } },
                label = "Ocorrência(s)",
                singleLine = false,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun NewFlightCandidateCard(
    candidate: ReviewFlightCandidate,
    isManual: Boolean,
    onUpdate: (ReviewFlightCandidate) -> Unit,
    onLinkToCiv: (FlightRecord) -> Unit,
    onSwitchToNewFlight: () -> Unit = {}
) {
    val rec = candidate.record
    val flightColors = LocalFlightColors.current
    val conflictFields = remember(candidate.validationWarnings) {
        candidate.validationWarnings.flatMap { it.affectedFields }.toSet()
    }
    var showLinkCivMenu by remember { mutableStateOf(false) }

    var milesText by remember {
        mutableStateOf(rec.navigationMiles?.let { String.format(Locale.US, "%.2f", it) }.orEmpty())
    }
    var lastSubmittedMiles by remember { mutableStateOf(rec.navigationMiles) }
    LaunchedEffect(rec.navigationMiles) {
        if (rec.navigationMiles != lastSubmittedMiles) {
            lastSubmittedMiles = rec.navigationMiles
            milesText = rec.navigationMiles?.let { String.format(Locale.US, "%.2f", it) }.orEmpty()
        }
    }
    var landingsText by remember(rec.landings) { mutableStateOf(rec.landings.toString()) }
    var cyclesText by remember(rec.cycles) { mutableStateOf(rec.cycles?.toString().orEmpty()) }
    var pobText by remember(rec.pob) { mutableStateOf(rec.pob?.toString().orEmpty()) }
    var lineNumText by remember(rec.logbookLineNumber) {
        mutableStateOf(rec.logbookLineNumber?.toString().orEmpty())
    }
    var maintRemText by remember(rec.maintenanceRemainingHours) {
        mutableStateOf(rec.maintenanceRemainingHours?.let { String.format(Locale.US, "%.1f", it) }.orEmpty())
    }

    fun updateRec(transform: (FlightRecord) -> FlightRecord) {
        onUpdate(candidate.copy(record = transform(rec)))
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!isManual) {
                    Checkbox(
                        checked = candidate.selectedForImport,
                        onCheckedChange = { checked -> onUpdate(candidate.copy(selectedForImport = checked)) }
                    )
                }
                FlowRow(
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                    itemVerticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (isManual) "Novo Voo Manual" else "Linha ${candidate.lineNumber} · ${rec.originIcao} → ${rec.destinationIcao}",
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.Bold
                    )
                    if (candidate.action == PhotoMatchAction.UPDATE_EXISTING && candidate.matchedExistingFlight != null) {
                        val hasDifferent = candidate.fieldDiffs.any { it.kind == PhotoFieldDiffKind.DIFFERENT }
                        StatusPill(
                            text = "Atualizar voo do log",
                            containerColor = if (hasDifferent) flightColors.warningContainer else MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = if (hasDifferent) flightColors.onWarningContainer else MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    } else if (candidate.action == PhotoMatchAction.SKIP_DUPLICATE || candidate.isDuplicate) {
                        StatusPill(
                            text = "Já completo no log",
                            containerColor = flightColors.warningContainer,
                            contentColor = flightColors.onWarningContainer
                        )
                    } else if (!isManual && rec.isOtherCanacFlight) {
                        StatusPill(
                            text = "Outro CANAC",
                            containerColor = MaterialTheme.colorScheme.surfaceVariant,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else if (!isManual) {
                        StatusPill(
                            text = "Novo voo",
                            containerColor = flightColors.successContainer,
                            contentColor = flightColors.onSuccessContainer
                        )
                    }
                }
            }

            if (!isManual) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Voo no meu CANAC (contar nas minhas horas)",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = !rec.isOtherCanacFlight,
                        onCheckedChange = { isMine ->
                            updateRec { it.copy(isOtherCanacFlight = !isMine) }
                        }
                    )
                }
            }

            if (!isManual && !rec.isOtherCanacFlight && candidate.alternativeCivCandidates.isNotEmpty()) {
                Box {
                    TextButton(onClick = { showLinkCivMenu = true }) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Vincular para complementar voo da CIV")
                    }
                    DropdownMenu(
                        expanded = showLinkCivMenu,
                        onDismissRequest = { showLinkCivMenu = false }
                    ) {
                        candidate.alternativeCivCandidates.forEach { alt ->
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        "${FlightTimeCalculator.formatIsoDateBr(alt.date)} · ${alt.originIcao}→${alt.destinationIcao} · ${FlightTimeCalculator.formatMinutesToHhmm(alt.effectiveTotalMinutes())}"
                                    )
                                },
                                onClick = {
                                    showLinkCivMenu = false
                                    onLinkToCiv(alt)
                                }
                            )
                        }
                    }
                }
            }

            if (!isManual && candidate.action == PhotoMatchAction.UPDATE_EXISTING && candidate.matchedExistingFlight != null) {
                FieldDiffsBanner(diffs = candidate.fieldDiffs)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = onSwitchToNewFlight) {
                        Text("Inserir como novo voo")
                    }
                }
            }

            if (!isManual && (candidate.action == PhotoMatchAction.INSERT_NEW || candidate.action == PhotoMatchAction.UPDATE_EXISTING)) {
                ValidationWarningsBanner(
                    warnings = candidate.validationWarnings,
                    okMessage = if (rec.hasLogbookClockTimes()) "Horários e totalizadores consistentes" else null
                )
            }

            if (candidate.isFetchingDecea) {
                Text(
                    text = "Consultando DECEA...",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            candidate.deceaLookupNote?.let { note ->
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = flightColors.warning
                )
            }

            if (candidate.deceaOriginSunriseUtc != null && candidate.deceaDestSunsetUtc != null) {
                Text(
                    text = "DECEA: Nascer ${rec.originIcao} ${candidate.deceaOriginSunriseUtc}Z · Pôr ${rec.destinationIcao} ${candidate.deceaDestSunsetUtc}Z",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            FormSectionLabel("Identificação")

            FlightTextField(
                value = rec.date,
                onValueChange = { v -> updateRec { it.copy(date = v) } },
                label = "Data (AAAA-MM-DD)",
                isError = ReviewField.DATE in conflictFields,
                modifier = Modifier.fillMaxWidth()
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = rec.aircraftRegistration,
                    onValueChange = { v -> updateRec { it.copy(aircraftRegistration = v.uppercase()) } },
                    label = "Matrícula",
                    isError = ReviewField.AIRCRAFT_REGISTRATION in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = rec.aircraftModel,
                    onValueChange = { v -> updateRec { it.copy(aircraftModel = v.uppercase()) } },
                    label = "Modelo",
                    isError = ReviewField.AIRCRAFT_MODEL in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = rec.originIcao,
                    onValueChange = { v -> updateRec { it.copy(originIcao = v.uppercase()) } },
                    label = "Origem ICAO",
                    isError = ReviewField.ORIGIN_ICAO in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = rec.destinationIcao,
                    onValueChange = { v -> updateRec { it.copy(destinationIcao = v.uppercase()) } },
                    label = "Destino ICAO",
                    isError = ReviewField.DESTINATION_ICAO in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            RoleDropdownField(
                selectedRoleName = rec.roleName,
                onRoleSelected = { role -> updateRec { it.copy(roleName = role) } }
            )

            FormSectionLabel("Horários (UTC)")

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UtcClockTimeTextField(
                    value = rec.engineStartUtc.orEmpty(),
                    onValueChange = { v -> updateRec { it.copy(engineStartUtc = v) } },
                    label = "Acionamento",
                    isError = ReviewField.ENGINE_START_UTC in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                UtcClockTimeTextField(
                    value = rec.takeoffUtc.orEmpty(),
                    onValueChange = { v -> updateRec { it.copy(takeoffUtc = v) } },
                    label = "Decolagem",
                    isError = ReviewField.TAKEOFF_UTC in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                UtcClockTimeTextField(
                    value = rec.landingUtc.orEmpty(),
                    onValueChange = { v -> updateRec { it.copy(landingUtc = v) } },
                    label = "Pouso",
                    isError = ReviewField.LANDING_UTC in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                UtcClockTimeTextField(
                    value = rec.engineCutoffUtc.orEmpty(),
                    onValueChange = { v -> updateRec { it.copy(engineCutoffUtc = v) } },
                    label = "Corte",
                    isError = ReviewField.ENGINE_CUTOFF_UTC in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            val hasWrittenRulesFromPhoto = !isManual && (
                candidate.writtenTotals?.vfr?.isPositive == true ||
                    candidate.writtenTotals?.ifrReal?.isPositive == true
                )

            if (!hasWrittenRulesFromPhoto) {
                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))

                RuleTransitionsEditor(
                    initialRule = rec.initialRule,
                    transitions = rec.ruleTransitions,
                    onInitialRuleChange = { rule ->
                        updateRec { it.copy(initialRule = rule) }
                    },
                    onTransitionsChange = { list ->
                        updateRec { it.copy(ruleTransitions = list) }
                    }
                )
            }

            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ToggleableDurationChip("TOTAL", rec.totalDuration)
                ToggleableDurationChip("DIU", rec.dayDuration)
                ToggleableDurationChip("NOT", rec.nightDuration)
                ToggleableDurationChip("VFR", rec.vfrDuration)
                ToggleableDurationChip("IFR-R", rec.ifrRealDuration)
                ToggleableDurationChip("Capota", rec.ifrHoodDuration)
                ToggleableDurationChip("Naveg.", rec.navigationDuration)
            }

            FormSectionLabel("Tempos de Voo")

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DualDurationTextField(
                    duration = rec.dayDuration,
                    onDurationChange = { d -> updateRec { it.copy(dayDuration = d) } },
                    label = "Diurno",
                    isError = ReviewField.DAY_DURATION in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                DualDurationTextField(
                    duration = rec.nightDuration,
                    onDurationChange = { d -> updateRec { it.copy(nightDuration = d) } },
                    label = "Noturno",
                    isError = ReviewField.NIGHT_DURATION in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DualDurationTextField(
                    duration = rec.totalDuration,
                    onDurationChange = { d -> updateRec { it.copy(totalDuration = d) } },
                    label = "Total",
                    isError = ReviewField.TOTAL_DURATION in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                DualDurationTextField(
                    duration = rec.navigationDuration,
                    onDurationChange = { d -> updateRec { it.copy(navigationDuration = d) } },
                    label = "Navegação",
                    isError = ReviewField.NAVIGATION_DURATION in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DualDurationTextField(
                    duration = rec.vfrDuration,
                    onDurationChange = { d -> updateRec { it.copy(vfrDuration = d) } },
                    label = "VFR",
                    isError = ReviewField.VFR_DURATION in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                DualDurationTextField(
                    duration = rec.ifrRealDuration,
                    onDurationChange = { d -> updateRec { it.copy(ifrRealDuration = d) } },
                    label = "IFR Real",
                    isError = ReviewField.IFR_REAL_DURATION in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                DualDurationTextField(
                    duration = rec.ifrHoodDuration,
                    onDurationChange = { d -> updateRec { it.copy(ifrHoodDuration = d) } },
                    label = "Sob-Capota",
                    isError = ReviewField.IFR_HOOD_DURATION in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = milesText,
                    onValueChange = { v ->
                        milesText = v
                        val parsedMiles = v.replace(",", ".").toDoubleOrNull()
                        lastSubmittedMiles = parsedMiles
                        updateRec { it.copy(navigationMiles = parsedMiles) }
                    },
                    label = "Milhas (NM)",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            FormSectionLabel("Operação e Diário")

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = rec.fuelTotal.orEmpty(),
                    onValueChange = { v -> updateRec { it.copy(fuelTotal = v) } },
                    label = "Combustível",
                    isError = ReviewField.FUEL_TOTAL in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = pobText,
                    onValueChange = { v ->
                        pobText = v
                        updateRec { it.copy(pob = v.toIntOrNull()) }
                    },
                    label = "POB",
                    isError = ReviewField.POB in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = landingsText,
                    onValueChange = { v ->
                        landingsText = v
                        updateRec { it.copy(landings = v.toIntOrNull() ?: 1) }
                    },
                    label = "Pousos",
                    isError = ReviewField.LANDINGS in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = cyclesText,
                    onValueChange = { v ->
                        cyclesText = v
                        updateRec { it.copy(cycles = v.toIntOrNull()) }
                    },
                    label = "Ciclos",
                    isError = ReviewField.CYCLES in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = rec.logbookNumber.orEmpty(),
                    onValueChange = { v -> updateRec { it.copy(logbookNumber = v) } },
                    label = "Diário Nº",
                    isError = ReviewField.LOGBOOK_NUMBER in conflictFields,
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = rec.logbookPageNumber.orEmpty(),
                    onValueChange = { v -> updateRec { it.copy(logbookPageNumber = v) } },
                    label = "Página",
                    isError = ReviewField.LOGBOOK_PAGE in conflictFields,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FlightTextField(
                    value = lineNumText,
                    onValueChange = { v ->
                        val digits = v.filter { it.isDigit() }
                        lineNumText = digits
                        updateRec { it.copy(logbookLineNumber = digits.toIntOrNull()) }
                    },
                    label = "Linha",
                    isError = ReviewField.LOGBOOK_LINE in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f)
                )
                FlightTextField(
                    value = maintRemText,
                    onValueChange = { v ->
                        maintRemText = v
                        updateRec { it.copy(maintenanceRemainingHours = v.replace(",", ".").toDoubleOrNull()) }
                    },
                    label = "Manut. Disp. (H)",
                    isError = ReviewField.MAINTENANCE_REMAINING in conflictFields,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                    modifier = Modifier.weight(1f)
                )
            }

            FlightTextField(
                value = rec.observations.orEmpty(),
                onValueChange = { v -> updateRec { it.copy(observations = v) } },
                label = "Observação",
                singleLine = false,
                modifier = Modifier.fillMaxWidth()
            )
            FlightTextField(
                value = rec.occurrencesNote.orEmpty(),
                onValueChange = { v -> updateRec { it.copy(occurrencesNote = v) } },
                label = "Ocorrência(s)",
                singleLine = false,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

@Composable
private fun FieldDiffsBanner(diffs: List<PhotoFieldDiff>) {
    if (diffs.isEmpty()) return
    val flightColors = LocalFlightColors.current
    val hasDifferent = diffs.any { it.kind == PhotoFieldDiffKind.DIFFERENT }
    val containerColor = if (hasDifferent) flightColors.warningContainer else MaterialTheme.colorScheme.secondaryContainer
    val contentColor = if (hasDifferent) flightColors.onWarningContainer else MaterialTheme.colorScheme.onSecondaryContainer

    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(
                text = if (hasDifferent) {
                    "Campos diferentes ou complementares detectados:"
                } else {
                    "Campos complementares detectados:"
                },
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = contentColor
            )
            diffs.forEach { diff ->
                val lineText = when (diff.kind) {
                    PhotoFieldDiffKind.COMPLEMENTARY ->
                        "• ${diff.fieldLabel}: ${diff.incomingValue} (complementar)"
                    PhotoFieldDiffKind.DIFFERENT ->
                        "• ${diff.fieldLabel}: log \"${diff.existingValue.orEmpty()}\" → foto \"${diff.incomingValue}\""
                }
                Text(
                    text = lineText,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentColor
                )
            }
        }
    }
}

@Composable
private fun ValidationWarningsBanner(
    warnings: List<ValidationWarning>,
    okMessage: String?
) {
    val flightColors = LocalFlightColors.current
    if (warnings.isNotEmpty()) {
        val hasCritical = warnings.any { it.isCritical }
        val containerColor = if (hasCritical) MaterialTheme.colorScheme.errorContainer else flightColors.warningContainer
        val contentColor = if (hasCritical) MaterialTheme.colorScheme.onErrorContainer else flightColors.onWarningContainer
        Card(
            colors = CardDefaults.cardColors(containerColor = containerColor),
            shape = RoundedCornerShape(12.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(
                modifier = Modifier.padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = contentColor, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Divergência detectada (revise os dados)",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Bold,
                        color = contentColor
                    )
                }
                warnings.forEach { w ->
                    Text(
                        text = "• ${w.message}",
                        style = MaterialTheme.typography.bodySmall,
                        color = contentColor
                    )
                }
            }
        }
    } else if (okMessage != null) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(vertical = 2.dp)
        ) {
            Icon(Icons.Default.Check, contentDescription = null, tint = flightColors.success, modifier = Modifier.size(15.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text(
                text = okMessage,
                style = MaterialTheme.typography.labelSmall,
                color = flightColors.success,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
