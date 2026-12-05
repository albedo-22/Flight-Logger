package com.flightlogger.app.ui.detail

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.unit.dp
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.domain.model.DurationOriginFormat
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.LogbookEnrichmentPatch
import com.flightlogger.app.ui.DeceaPairResult
import com.flightlogger.app.ui.components.CivStatusBadge
import com.flightlogger.app.ui.components.DualDurationTextField
import com.flightlogger.app.ui.components.FlightTextField
import com.flightlogger.app.ui.components.FormSectionLabel
import com.flightlogger.app.ui.components.InfoLine
import com.flightlogger.app.ui.components.MultilineInfoBlock
import com.flightlogger.app.ui.components.RoleDropdownField
import com.flightlogger.app.ui.components.RuleTransitionsEditor
import com.flightlogger.app.ui.components.StatusPill
import com.flightlogger.app.ui.components.ToggleableDurationChip
import com.flightlogger.app.ui.components.UtcClockTimeTextField
import com.flightlogger.app.ui.log.formatIsoDateBr
import com.flightlogger.app.ui.theme.LocalFlightColors
import kotlinx.coroutines.delay
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FlightDetailScreen(
    flight: FlightRecord,
    onBack: () -> Unit,
    onMarkCivRegistered: () -> Unit,
    onUpdateFlight: (FlightRecord) -> Unit,
    onEnrichCivLogbook: (LogbookEnrichmentPatch) -> Unit,
    onDeleteFlight: () -> Unit,
    onRecalculateLocally: (FlightRecord, String?, String?) -> FlightRecord,
    onFetchDeceaPair: suspend (String, String, String) -> DeceaPairResult
) {
    var isEditing by remember(flight.id) { mutableStateOf(false) }
    var showConfirmCivDialog by remember { mutableStateOf(false) }
    var showDeleteDialog by remember { mutableStateOf(false) }

    BackHandler(enabled = isEditing) {
        isEditing = false
    }
    BackHandler(enabled = !isEditing) {
        onBack()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    val title = if (flight.originIcao.isNotBlank() || flight.destinationIcao.isNotBlank()) {
                        "${flight.originIcao} → ${flight.destinationIcao}"
                    } else "Detalhes do Voo"
                    Text(title, fontFamily = FontFamily.Monospace)
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Voltar")
                    }
                },
                actions = {
                    if (!flight.isCivRegistered && !isEditing) {
                        IconButton(onClick = { showDeleteDialog = true }) {
                            Icon(Icons.Default.Delete, contentDescription = "Excluir voo")
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            if (!isEditing && !flight.isSimulatorOnly()) {
                FloatingActionButton(
                    onClick = { isEditing = true },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = if (flight.isCivRegistered) "Editar dados do diário" else "Editar voo"
                    )
                }
            }
        }
    ) { innerPadding ->
        if (isEditing && flight.isCivRegistered) {
            LogbookOnlyEditBody(
                flight = flight,
                onCancel = { isEditing = false },
                onSave = { patch ->
                    onEnrichCivLogbook(patch)
                    isEditing = false
                },
                modifier = Modifier.padding(innerPadding)
            )
        } else if (isEditing && !flight.isCivRegistered) {
            FlightEditBody(
                initial = flight,
                onCancel = { isEditing = false },
                onSave = { updated ->
                    onUpdateFlight(updated)
                    isEditing = false
                },
                onRecalculateLocally = onRecalculateLocally,
                onFetchDeceaPair = onFetchDeceaPair,
                modifier = Modifier.padding(innerPadding)
            )
        } else {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
                    .verticalScroll(rememberScrollState())
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                val flightColors = LocalFlightColors.current
                if (flight.isCivRegistered) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = flightColors.successContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(Icons.Default.Lock, contentDescription = null, tint = flightColors.onSuccessContainer)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Registro cadastrado na CIV (${flight.civRegisteredAt ?: "ANAC"}). Somente leitura — não pode mais ser editado.",
                                style = MaterialTheme.typography.bodySmall,
                                color = flightColors.onSuccessContainer,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                } else if (flight.isOtherCanacFlight) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(
                            text = "Voo de outro CANAC (${flight.pilotCanac ?: "não informado"}). Contabilizado na célula, manutenção e consumo da aeronave, e excluído das suas horas no Dashboard.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.padding(12.dp)
                        )
                    }
                }

                // Header Summary
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = formatIsoDateBr(flight.date),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            if (flight.isOtherCanacFlight) {
                                StatusPill(
                                    text = "Outro CANAC",
                                    containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            } else {
                                CivStatusBadge(isCivRegistered = flight.isCivRegistered)
                            }
                        }
                        Spacer(modifier = Modifier.height(6.dp))
                        InfoLine("Matrícula / Modelo", "${flight.aircraftRegistration} · ${flight.aircraftModel}")
                        InfoLine("Função (CIV)", flight.roleName)
                        flight.habilitacao?.let { InfoLine("Habilitação", it) }
                        if (flight.logbookNumber != null || flight.logbookPageNumber != null || flight.logbookLineNumber != null) {
                            InfoLine(
                                "Diário / Pág. / Linha",
                                "${flight.logbookNumber ?: "-"} · Pág. ${flight.logbookPageNumber ?: "-"} · L${flight.logbookLineNumber?.toString()?.padStart(2, '0') ?: "-"}"
                            )
                        }
                        flight.pilotCanac?.let { InfoLine("CANAC", it) }
                        flight.participatingPilot?.let { InfoLine("Piloto Participante", it) }
                    }
                }

                // Durations (tap any chip to toggle HH:MM vs 0.0h)
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text(
                            text = "Tempos de Voo",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Toque para alternar HH:MM ↔ Decimal",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            ToggleableDurationChip("TOTAL", flight.totalDuration)
                            ToggleableDurationChip("Diurno", flight.dayDuration)
                            ToggleableDurationChip("Noturno", flight.nightDuration)
                            ToggleableDurationChip("VFR", flight.vfrDuration)
                            ToggleableDurationChip("IFR Real", flight.ifrRealDuration)
                            ToggleableDurationChip("IFR Capota", flight.ifrHoodDuration)
                            ToggleableDurationChip("Navegação", flight.navigationDuration)
                            if ((flight.simulatorDuration.minutes ?: 0) > 0) {
                                ToggleableDurationChip("Simulador", flight.simulatorDuration)
                            }
                        }
                    }
                }

                // Logbook & CIV Extra Details
                Card(
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Text("Horários & Operação", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                        Spacer(modifier = Modifier.height(8.dp))
                        InfoLine("Acionamento (UTC)", flight.engineStartUtc ?: "-")
                        InfoLine("Decolagem (UTC)", flight.takeoffUtc ?: "-")
                        InfoLine("Pouso (UTC)", flight.landingUtc ?: "-")
                        InfoLine("Corte (UTC)", flight.engineCutoffUtc ?: "-")
                        HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                        InfoLine("Pousos / Ciclos", "${flight.landings} / ${flight.cycles ?: "-"}")
                        InfoLine("Combustível Total", flight.fuelTotal ?: "-")
                        InfoLine("POB / Carga", "${flight.pob ?: "-"} / ${flight.cargo ?: "-"}")
                        InfoLine(
                            "Milhas de Navegação",
                            flight.navigationMiles?.let { String.format(Locale.US, "%.2f NM", it) } ?: "-"
                        )
                        flight.natureza?.let { InfoLine("Natureza", it) }
                        flight.maintenanceRemainingHours?.let { rem ->
                            InfoLine(
                                "Manutenção (${flight.maintenanceNextType ?: "Próx."})",
                                String.format(Locale.US, "%.1f H (Próx. %.1f H)", rem, flight.maintenanceNextAtHours ?: 0.0)
                            )
                        }
                        flight.observations?.takeIf { it.isNotBlank() }?.let {
                            HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                            MultilineInfoBlock("Observação", it)
                        }
                        flight.occurrencesNote?.takeIf { it.isNotBlank() }?.let {
                            MultilineInfoBlock("Ocorrência(s)", it)
                        }
                    }
                }

                // Helper card for filling ANAC Digital CIV when still pending (only for user's flights)
                if (!flight.isCivRegistered && flight.isUserFlight()) {
                    Card(
                        colors = CardDefaults.cardColors(
                            containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.6f)
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "Conferência para CIV Digital (ANAC)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            InfoLine("1. Data", formatIsoDateBr(flight.date))
                            InfoLine("2. Matrícula", flight.aircraftRegistrationNormalized)
                            InfoLine("3. Função", flight.roleName)
                            InfoLine("4. Origem → Destino", "${flight.originIcao} → ${flight.destinationIcao}")
                            InfoLine("5. Pousos", flight.landings.toString())
                            InfoLine("6. Diurno (HH:MM)", FlightTimeCalculator.formatMinutesToHhmm(flight.dayDuration.minutes))
                            InfoLine("7. Noturno (HH:MM)", FlightTimeCalculator.formatMinutesToHhmm(flight.nightDuration.minutes))
                            InfoLine("8. Navegação (HH:MM)", FlightTimeCalculator.formatMinutesToHhmm(flight.navigationDuration.minutes))
                            InfoLine("9. Instrumento / IFR (HH:MM)", FlightTimeCalculator.formatMinutesToHhmm(flight.ifrRealDuration.minutes))
                            InfoLine("10. Capota (HH:MM)", FlightTimeCalculator.formatMinutesToHhmm(flight.ifrHoodDuration.minutes))
                            InfoLine(
                                "11. Milhas de Navegação",
                                flight.navigationMiles?.let { String.format(Locale.US, "%.2f", it).replace(".", ",") } ?: "0,00"
                            )
                        }
                    }

                    Button(
                        onClick = { showConfirmCivDialog = true },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp)
                    ) {
                        Icon(Icons.Default.Verified, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Marcar como Cadastrado na CIV Digital")
                    }
                }
            }
        }
    }

    if (showConfirmCivDialog) {
        AlertDialog(
            onDismissRequest = { showConfirmCivDialog = false },
            title = { Text("Confirmar cadastro na CIV?") },
            text = {
                Text("Após marcar este voo como cadastrado na CIV Digital da ANAC, ele ficará bloqueado permanentemente e não poderá mais ser editado ou excluído.")
            },
            confirmButton = {
                Button(onClick = {
                    showConfirmCivDialog = false
                    onMarkCivRegistered()
                }) {
                    Text("Confirmar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showConfirmCivDialog = false }) {
                    Text("Cancelar")
                }
            }
        )
    }

    if (showDeleteDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteDialog = false },
            title = { Text("Excluir voo?") },
            text = { Text("Deseja realmente excluir este lançamento do diário?") },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        showDeleteDialog = false
                        onDeleteFlight()
                    }
                ) {
                    Text("Excluir")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteDialog = false }) {
                    Text("Cancelar")
                }
            }
        )
    }
}

@Composable
private fun FlightEditBody(
    initial: FlightRecord,
    onCancel: () -> Unit,
    onSave: (FlightRecord) -> Unit,
    onRecalculateLocally: (FlightRecord, String?, String?) -> FlightRecord,
    onFetchDeceaPair: suspend (String, String, String) -> DeceaPairResult,
    modifier: Modifier = Modifier
) {
    val flightColors = LocalFlightColors.current
    var draft by remember(initial.id) { mutableStateOf(initial) }
    var deceaSunriseUtc by remember(initial.id) { mutableStateOf<String?>(null) }
    var deceaSunsetUtc by remember(initial.id) { mutableStateOf<String?>(null) }
    var deceaNote by remember(initial.id) { mutableStateOf<String?>(null) }
    var isFetchingDecea by remember(initial.id) { mutableStateOf(false) }
    var hasEditedDeceaInputs by remember(initial.id) { mutableStateOf(false) }

    val isoDateRegex = remember { Regex("^\\d{4}-\\d{2}-\\d{2}$") }
    val cleanDate = draft.date.trim()
    val cleanOrig = draft.originIcao.trim().uppercase()
    val cleanDest = draft.destinationIcao.trim().uppercase()

    LaunchedEffect(cleanDate, cleanOrig, cleanDest) {
        if (!isoDateRegex.matches(cleanDate) || cleanOrig.length < 3 || cleanDest.length < 3) {
            deceaSunriseUtc = null
            deceaSunsetUtc = null
            deceaNote = null
            isFetchingDecea = false
            return@LaunchedEffect
        }
        val editedByUser = hasEditedDeceaInputs
        if (editedByUser) {
            isFetchingDecea = true
            delay(450L)
        }
        val res = onFetchDeceaPair(cleanOrig, cleanDest, cleanDate)
        deceaSunriseUtc = res.sunriseUtc
        deceaSunsetUtc = res.sunsetUtc
        deceaNote = res.note
        isFetchingDecea = false
        if (editedByUser) {
            val recalc = onRecalculateLocally(draft, res.sunriseUtc, res.sunsetUtc)
            draft = if (res.navigationMiles != null) {
                recalc.copy(navigationMiles = res.navigationMiles)
            } else {
                recalc
            }
        }
    }

    var milesText by remember(initial.id) {
        mutableStateOf(draft.navigationMiles?.let { String.format(Locale.US, "%.2f", it) }.orEmpty())
    }
    var lastSubmittedMiles by remember(initial.id) { mutableStateOf(draft.navigationMiles) }
    LaunchedEffect(draft.navigationMiles) {
        if (draft.navigationMiles != lastSubmittedMiles) {
            lastSubmittedMiles = draft.navigationMiles
            milesText = draft.navigationMiles?.let { String.format(Locale.US, "%.2f", it) }.orEmpty()
        }
    }

    var landingsText by remember(initial.id) { mutableStateOf(draft.landings.toString()) }
    var cyclesText by remember(initial.id) { mutableStateOf(draft.cycles?.toString().orEmpty()) }
    var pobText by remember(initial.id) { mutableStateOf(draft.pob?.toString().orEmpty()) }
    var lineNumText by remember(initial.id) { mutableStateOf(draft.logbookLineNumber?.toString().orEmpty()) }
    var maintRemText by remember(initial.id) {
        mutableStateOf(draft.maintenanceRemainingHours?.let { String.format(Locale.US, "%.1f", it) }.orEmpty())
    }

    fun updateAndRecalculate(transform: (FlightRecord) -> FlightRecord) {
        draft = onRecalculateLocally(transform(draft), deceaSunriseUtc, deceaSunsetUtc)
    }

    fun buildCurrentRecord(): FlightRecord {
        return draft.copy(
            navigationMiles = milesText.replace(",", ".").toDoubleOrNull(),
            landings = landingsText.toIntOrNull() ?: 1,
            cycles = cyclesText.toIntOrNull(),
            pob = pobText.toIntOrNull(),
            logbookLineNumber = lineNumText.toIntOrNull(),
            maintenanceRemainingHours = maintRemText.replace(",", ".").toDoubleOrNull()
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        FormSectionLabel("Identificação")

        FlightTextField(
            value = draft.date,
            onValueChange = { v ->
                hasEditedDeceaInputs = true
                draft = draft.copy(date = v)
            },
            label = "Data (AAAA-MM-DD)",
            modifier = Modifier.fillMaxWidth()
        )
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlightTextField(
                value = draft.aircraftRegistration,
                onValueChange = { draft = draft.copy(aircraftRegistration = it.uppercase()) },
                label = "Matrícula",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = draft.aircraftModel,
                onValueChange = { draft = draft.copy(aircraftModel = it.uppercase()) },
                label = "Modelo",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlightTextField(
                value = draft.originIcao,
                onValueChange = { v ->
                    hasEditedDeceaInputs = true
                    updateAndRecalculate { it.copy(originIcao = v.uppercase()) }
                },
                label = "Origem ICAO",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = draft.destinationIcao,
                onValueChange = { v ->
                    hasEditedDeceaInputs = true
                    updateAndRecalculate { it.copy(destinationIcao = v.uppercase()) }
                },
                label = "Destino ICAO",
                modifier = Modifier.weight(1f)
            )
        }

        RoleDropdownField(
            selectedRoleName = draft.roleName,
            onRoleSelected = { draft = draft.copy(roleName = it) }
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Voo no meu CANAC (contar nas minhas horas)",
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Switch(
                checked = !draft.isOtherCanacFlight,
                onCheckedChange = { isMine -> draft = draft.copy(isOtherCanacFlight = !isMine) }
            )
        }

        FormSectionLabel("Horários (UTC)")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UtcClockTimeTextField(
                value = draft.engineStartUtc.orEmpty(),
                onValueChange = { v -> updateAndRecalculate { it.copy(engineStartUtc = v) } },
                label = "Acionamento",
                modifier = Modifier.weight(1f)
            )
            UtcClockTimeTextField(
                value = draft.takeoffUtc.orEmpty(),
                onValueChange = { v -> updateAndRecalculate { it.copy(takeoffUtc = v) } },
                label = "Decolagem",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UtcClockTimeTextField(
                value = draft.landingUtc.orEmpty(),
                onValueChange = { v -> updateAndRecalculate { it.copy(landingUtc = v) } },
                label = "Pouso",
                modifier = Modifier.weight(1f)
            )
            UtcClockTimeTextField(
                value = draft.engineCutoffUtc.orEmpty(),
                onValueChange = { v -> updateAndRecalculate { it.copy(engineCutoffUtc = v) } },
                label = "Corte",
                modifier = Modifier.weight(1f)
            )
        }

        val hideRuleEditor = initial.source == FlightSource.LOGBOOK_PHOTO &&
            (initial.vfrDuration.originFormat != DurationOriginFormat.CALCULATED ||
                initial.ifrRealDuration.originFormat != DurationOriginFormat.CALCULATED)

        if (!hideRuleEditor) {
            RuleTransitionsEditor(
                initialRule = draft.initialRule,
                transitions = draft.ruleTransitions,
                onInitialRuleChange = { rule -> updateAndRecalculate { it.copy(initialRule = rule) } },
                onTransitionsChange = { list -> updateAndRecalculate { it.copy(ruleTransitions = list) } }
            )
        }

        if (isFetchingDecea) {
            Text(
                text = "Consultando DECEA...",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary
            )
        } else if (deceaSunriseUtc != null && deceaSunsetUtc != null) {
            Text(
                text = "DECEA: Nascer $cleanOrig ${deceaSunriseUtc}Z · Pôr $cleanDest ${deceaSunsetUtc}Z",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.secondary
            )
        }
        deceaNote?.let { note ->
            Text(
                text = note,
                style = MaterialTheme.typography.bodySmall,
                color = flightColors.warning
            )
        }

        FormSectionLabel("Tempos de Voo")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DualDurationTextField(
                duration = draft.dayDuration,
                onDurationChange = { draft = draft.copy(dayDuration = it) },
                label = "Diurno",
                modifier = Modifier.weight(1f)
            )
            DualDurationTextField(
                duration = draft.nightDuration,
                onDurationChange = { draft = draft.copy(nightDuration = it) },
                label = "Noturno",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DualDurationTextField(
                duration = draft.totalDuration,
                onDurationChange = { draft = draft.copy(totalDuration = it) },
                label = "Total",
                modifier = Modifier.weight(1f)
            )
            DualDurationTextField(
                duration = draft.navigationDuration,
                onDurationChange = { draft = draft.copy(navigationDuration = it) },
                label = "Navegação",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DualDurationTextField(
                duration = draft.vfrDuration,
                onDurationChange = { draft = draft.copy(vfrDuration = it) },
                label = "VFR",
                modifier = Modifier.weight(1f)
            )
            DualDurationTextField(
                duration = draft.ifrRealDuration,
                onDurationChange = { draft = draft.copy(ifrRealDuration = it) },
                label = "IFR Real",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DualDurationTextField(
                duration = draft.ifrHoodDuration,
                onDurationChange = { draft = draft.copy(ifrHoodDuration = it) },
                label = "Sob-Capota",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = milesText,
                onValueChange = { v ->
                    milesText = v
                    val parsedMiles = v.replace(",", ".").toDoubleOrNull()
                    lastSubmittedMiles = parsedMiles
                    draft = draft.copy(navigationMiles = parsedMiles)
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
                value = draft.fuelTotal.orEmpty(),
                onValueChange = { draft = draft.copy(fuelTotal = it) },
                label = "Combustível",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = pobText,
                onValueChange = { pobText = it },
                label = "POB",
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
                onValueChange = { landingsText = it },
                label = "Pousos",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = cyclesText,
                onValueChange = { cyclesText = it },
                label = "Ciclos",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlightTextField(
                value = draft.logbookNumber.orEmpty(),
                onValueChange = { draft = draft.copy(logbookNumber = it) },
                label = "Diário Nº",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = draft.logbookPageNumber.orEmpty(),
                onValueChange = { draft = draft.copy(logbookPageNumber = it) },
                label = "Página",
                modifier = Modifier.weight(1f)
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlightTextField(
                value = lineNumText,
                onValueChange = { lineNumText = it.filter { ch -> ch.isDigit() } },
                label = "Linha",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = maintRemText,
                onValueChange = { maintRemText = it },
                label = "Manut. Disp. (H)",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
        }
        FlightTextField(
            value = draft.observations.orEmpty(),
            onValueChange = { draft = draft.copy(observations = it) },
            label = "Observação",
            singleLine = false,
            modifier = Modifier.fillMaxWidth()
        )
        FlightTextField(
            value = draft.occurrencesNote.orEmpty(),
            onValueChange = { draft = draft.copy(occurrencesNote = it) },
            label = "Ocorrência(s)",
            singleLine = false,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text("Cancelar")
            }
            Button(
                onClick = { onSave(buildCurrentRecord()) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Salvar")
            }
        }
    }
}

@Composable
private fun LogbookOnlyEditBody(
    flight: FlightRecord,
    onCancel: () -> Unit,
    onSave: (LogbookEnrichmentPatch) -> Unit,
    modifier: Modifier = Modifier
) {
    var patch by remember(flight.id) { mutableStateOf(flight.toLogbookEnrichmentPatch()) }
    var pobText by remember(flight.id) { mutableStateOf(patch.pob?.toString().orEmpty()) }
    var cyclesText by remember(flight.id) { mutableStateOf(patch.cycles?.toString().orEmpty()) }
    var lineNumText by remember(flight.id) { mutableStateOf(patch.logbookLineNumber?.toString().orEmpty()) }
    var maintNextAtText by remember(flight.id) {
        mutableStateOf(patch.maintenanceNextAtHours?.let { String.format(Locale.US, "%.1f", it) }.orEmpty())
    }
    var maintRemText by remember(flight.id) {
        mutableStateOf(patch.maintenanceRemainingHours?.let { String.format(Locale.US, "%.1f", it) }.orEmpty())
    }

    val flightColors = LocalFlightColors.current
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Card(
            colors = CardDefaults.cardColors(containerColor = flightColors.successContainer),
            modifier = Modifier.fillMaxWidth()
        ) {
            Column(modifier = Modifier.padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        Icons.Default.Lock,
                        contentDescription = null,
                        tint = flightColors.onSuccessContainer,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Dados oficiais da CIV (inalteráveis)",
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.Bold,
                        color = flightColors.onSuccessContainer
                    )
                }
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "${formatIsoDateBr(flight.date)} · ${flight.aircraftRegistration} (${flight.aircraftModel}) · ${flight.originIcao} → ${flight.destinationIcao} · Total ${FlightTimeCalculator.formatMinutesToHhmm(flight.effectiveTotalMinutes())} · ${flight.roleName}",
                    style = MaterialTheme.typography.bodySmall,
                    color = flightColors.onSuccessContainer
                )
            }
        }

        Text(
            text = "Campos exclusivos do Diário de Bordo",
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold
        )

        FormSectionLabel("Horários (UTC)")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UtcClockTimeTextField(
                value = patch.engineStartUtc.orEmpty(),
                onValueChange = { patch = patch.copy(engineStartUtc = it) },
                label = "Acionamento",
                modifier = Modifier.weight(1f)
            )
            UtcClockTimeTextField(
                value = patch.takeoffUtc.orEmpty(),
                onValueChange = { patch = patch.copy(takeoffUtc = it) },
                label = "Decolagem",
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            UtcClockTimeTextField(
                value = patch.landingUtc.orEmpty(),
                onValueChange = { patch = patch.copy(landingUtc = it) },
                label = "Pouso",
                modifier = Modifier.weight(1f)
            )
            UtcClockTimeTextField(
                value = patch.engineCutoffUtc.orEmpty(),
                onValueChange = { patch = patch.copy(engineCutoffUtc = it) },
                label = "Corte",
                modifier = Modifier.weight(1f)
            )
        }

        FormSectionLabel("Operação")

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlightTextField(
                value = patch.fuelTotal.orEmpty(),
                onValueChange = { patch = patch.copy(fuelTotal = it) },
                label = "Combustível",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = patch.cargo.orEmpty(),
                onValueChange = { patch = patch.copy(cargo = it) },
                label = "Carga",
                modifier = Modifier.weight(1f)
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlightTextField(
                value = pobText,
                onValueChange = {
                    pobText = it
                    patch = patch.copy(pob = it.toIntOrNull())
                },
                label = "POB",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = cyclesText,
                onValueChange = {
                    cyclesText = it
                    patch = patch.copy(cycles = it.toIntOrNull())
                },
                label = "Ciclos",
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
                onValueChange = { patch = patch.copy(natureza = it) },
                label = "Natureza",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = patch.pilotCanac.orEmpty(),
                onValueChange = { patch = patch.copy(pilotCanac = it) },
                label = "CANAC",
                modifier = Modifier.weight(1f)
            )
        }

        FormSectionLabel("Diário de Bordo")

        FlightTextField(
            value = patch.logbookNumber.orEmpty(),
            onValueChange = { patch = patch.copy(logbookNumber = it) },
            label = "Diário Nº",
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlightTextField(
                value = patch.logbookPageNumber.orEmpty(),
                onValueChange = { patch = patch.copy(logbookPageNumber = it) },
                label = "Página",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = lineNumText,
                onValueChange = {
                    val digits = it.filter { ch -> ch.isDigit() }
                    lineNumText = digits
                    patch = patch.copy(logbookLineNumber = digits.toIntOrNull())
                },
                label = "Linha",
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
                onValueChange = { patch = patch.copy(maintenanceNextType = it) },
                label = "Próx. Manut.",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = maintNextAtText,
                onValueChange = {
                    maintNextAtText = it
                    patch = patch.copy(maintenanceNextAtHours = it.replace(",", ".").toDoubleOrNull())
                },
                label = "Célula Próx. (H)",
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                modifier = Modifier.weight(1f)
            )
        }

        FlightTextField(
            value = maintRemText,
            onValueChange = {
                maintRemText = it
                patch = patch.copy(maintenanceRemainingHours = it.replace(",", ".").toDoubleOrNull())
            },
            label = "Manut. Disponível (H)",
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            modifier = Modifier.fillMaxWidth()
        )

        FormSectionLabel("Aeronave")

        FlightTextField(
            value = patch.aircraftManufacturer.orEmpty(),
            onValueChange = { patch = patch.copy(aircraftManufacturer = it) },
            label = "Fabricante",
            modifier = Modifier.fillMaxWidth()
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FlightTextField(
                value = patch.aircraftSerialNumber.orEmpty(),
                onValueChange = { patch = patch.copy(aircraftSerialNumber = it) },
                label = "Nº de Série",
                modifier = Modifier.weight(1f)
            )
            FlightTextField(
                value = patch.aircraftCategory.orEmpty(),
                onValueChange = { patch = patch.copy(aircraftCategory = it) },
                label = "Cat. Reg.",
                modifier = Modifier.weight(1f)
            )
        }

        FlightTextField(
            value = patch.occurrencesNote.orEmpty(),
            onValueChange = { patch = patch.copy(occurrencesNote = it) },
            label = "Ocorrência(s)",
            singleLine = false,
            modifier = Modifier.fillMaxWidth()
        )

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlinedButton(onClick = onCancel, modifier = Modifier.weight(1f)) {
                Text("Cancelar")
            }
            Button(
                onClick = { onSave(patch) },
                modifier = Modifier.weight(1f)
            ) {
                Icon(Icons.Default.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(modifier = Modifier.width(6.dp))
                Text("Salvar Diário")
            }
        }
    }
}
