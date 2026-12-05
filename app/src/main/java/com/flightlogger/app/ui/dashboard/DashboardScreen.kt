package com.flightlogger.app.ui.dashboard

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.FilterAltOff
import androidx.compose.material.icons.filled.FlightTakeoff
import androidx.compose.material.icons.filled.LocalGasStation
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.NotificationsOff
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.TouchApp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flightlogger.app.domain.logic.AircraftHealthEvaluator
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.domain.model.AircraftHealthStatus
import com.flightlogger.app.domain.model.AlertSeverity
import com.flightlogger.app.domain.model.DashboardFilter
import com.flightlogger.app.domain.model.DashboardSummary
import com.flightlogger.app.domain.model.IfrFilterType
import com.flightlogger.app.domain.model.PeriodFilterType
import com.flightlogger.app.ui.components.FlightTextField
import com.flightlogger.app.ui.components.StatusPill
import com.flightlogger.app.ui.components.formatMinutesDisplay
import com.flightlogger.app.ui.theme.LocalFlightColors
import java.time.LocalDate
import java.util.Locale

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(
    summary: DashboardSummary,
    filter: DashboardFilter,
    aircraftStatuses: List<AircraftHealthStatus>,
    pendingCivCount: Int,
    canacConfigured: Boolean,
    onToggleRole: (String) -> Unit,
    onToggleModel: (String) -> Unit,
    onSelectRegistration: (String?) -> Unit,
    onTogglePeriod: (PeriodFilterType) -> Unit,
    onToggleIfr: (IfrFilterType) -> Unit,
    onClearFilters: () -> Unit,
    onSaveManualVorCheck: (String, String, Boolean, String?) -> Unit,
    onToggleMuteAircraft: (String) -> Unit,
    onOpenSettingsForCanac: () -> Unit,
    onOpenPendingCivLog: () -> Unit,
    modifier: Modifier = Modifier
) {
    var showDecimalTotal by remember { mutableStateOf(false) }
    var vorDialogPrefillReg by remember { mutableStateOf<String?>(null) }
    var showVorDialog by remember { mutableStateOf(false) }
    var showMutedAircraft by remember { mutableStateOf(false) }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        if (!canacConfigured) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.errorContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "CANAC não configurado",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = "Configure seu CANAC para registrar fotos, lançamentos manuais ou importar CIV.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                        TextButton(onClick = onOpenSettingsForCanac) {
                            Text("Configurar")
                        }
                    }
                }
            }
        }

        // Hero Totalizer Card
        item {
            Card(
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.primary
                ),
                shape = RoundedCornerShape(20.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { showDecimalTotal = !showDecimalTotal }
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(
                                Icons.Default.FlightTakeoff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f),
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Total de Horas Filtradas",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.85f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.15f)
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.TouchApp,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimary,
                                    modifier = Modifier.size(13.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = if (showDecimalTotal) "Decimal" else "HH:MM",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = formatMinutesDisplay(summary.totalMinutes, showDecimalTotal),
                        style = MaterialTheme.typography.displayMedium.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(modifier = Modifier.height(12.dp))
                    FlowRow(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(20.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        MetricPill("Voos", summary.flightCount.toString())
                        MetricPill("Pousos", summary.totalLandings.toString())
                        MetricPill(
                            "Navegação",
                            String.format(Locale.US, "%.1f NM", summary.totalNavigationMiles)
                        )
                        if (summary.totalSimulatorMinutes > 0) {
                            MetricPill(
                                "Simulador",
                                formatMinutesDisplay(summary.totalSimulatorMinutes, showDecimalTotal)
                            )
                        }
                    }
                }
            }
        }

        if (pendingCivCount > 0) {
            item {
                Card(
                    onClick = onOpenPendingCivLog,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$pendingCivCount voo(s) pendente(s) de lançamento na CIV Digital",
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Ver",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.secondary,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Aircraft Health: Check VOR & Maintenance Status
        item {
            val (activeStatuses, mutedStatuses) = remember(aircraftStatuses) {
                aircraftStatuses.partition { !it.isMuted }
            }

            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Status das Aeronaves",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(
                            onClick = {
                                vorDialogPrefillReg = activeStatuses.firstOrNull()?.registration ?: ""
                                showVorDialog = true
                            }
                        ) {
                            Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Check VOR", maxLines = 1, softWrap = false)
                        }
                    }

                    if (activeStatuses.isEmpty()) {
                        Text(
                            text = "Nenhuma aeronave monitorada ainda. Fotografe um diário com Check VOR ou manutenção, ou toque em + Check VOR.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        activeStatuses.forEachIndexed { idx, status ->
                            if (idx > 0) {
                                HorizontalDivider(modifier = Modifier.padding(vertical = 2.dp))
                            }
                            AircraftStatusRow(
                                status = status,
                                onUpdateVor = {
                                    vorDialogPrefillReg = status.registration
                                    showVorDialog = true
                                },
                                onToggleMute = { onToggleMuteAircraft(status.registrationNormalized) }
                            )
                        }
                    }

                    if (mutedStatuses.isNotEmpty()) {
                        TextButton(
                            onClick = { showMutedAircraft = !showMutedAircraft },
                            modifier = Modifier.align(Alignment.End)
                        ) {
                            Text(
                                if (showMutedAircraft) "Ocultar silenciadas (${mutedStatuses.size})"
                                else "Mostrar ${mutedStatuses.size} silenciada(s)"
                            )
                        }
                        if (showMutedAircraft) {
                            mutedStatuses.forEach { muted ->
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${muted.registration}${muted.model?.let { " · $it" }.orEmpty()}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        modifier = Modifier.weight(1f)
                                    )
                                    Spacer(modifier = Modifier.width(8.dp))
                                    TextButton(onClick = { onToggleMuteAircraft(muted.registrationNormalized) }) {
                                        Icon(Icons.Default.NotificationsActive, contentDescription = null, modifier = Modifier.size(16.dp))
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text("Reativar", maxLines = 1, softWrap = false)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }

        // Filter Panel
        item {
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
                            text = "Filtros Customizáveis",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        val hasFilters = filter.selectedRoles.isNotEmpty() ||
                            filter.selectedModels.isNotEmpty() ||
                            filter.selectedRegistrationNormalized != null ||
                            filter.periodFilter.isNotEmpty() ||
                            filter.ifrFilter.isNotEmpty()
                        if (hasFilters) {
                            TextButton(onClick = onClearFilters) {
                                Icon(Icons.Default.FilterAltOff, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Limpar")
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text("Período (Diurno / Noturno)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = filter.periodFilter.contains(PeriodFilterType.DAY),
                            onClick = { onTogglePeriod(PeriodFilterType.DAY) },
                            enabled = filter.canTogglePeriod(),
                            label = { Text("Diurno") }
                        )
                        FilterChip(
                            selected = filter.periodFilter.contains(PeriodFilterType.NIGHT),
                            onClick = { onTogglePeriod(PeriodFilterType.NIGHT) },
                            enabled = filter.canTogglePeriod(),
                            label = { Text("Noturno") }
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Text("Condição IFR (Real / Sob-Capota)", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        FilterChip(
                            selected = filter.ifrFilter.contains(IfrFilterType.IFR_REAL),
                            onClick = { onToggleIfr(IfrFilterType.IFR_REAL) },
                            enabled = filter.canToggleIfr(),
                            label = { Text("IFR Real") }
                        )
                        FilterChip(
                            selected = filter.ifrFilter.contains(IfrFilterType.IFR_HOOD),
                            onClick = { onToggleIfr(IfrFilterType.IFR_HOOD) },
                            enabled = filter.canToggleIfr(),
                            label = { Text("IFR Sob-Capota") }
                        )
                    }
                    if (!filter.canToggleIfr() || !filter.canTogglePeriod()) {
                        Text(
                            text = "Diurno/Noturno e IFR são filtros exclusivos entre si.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    if (summary.availableRoles.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Função a Bordo", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            summary.availableRoles.forEach { role ->
                                FilterChip(
                                    selected = filter.selectedRoles.contains(role),
                                    onClick = { onToggleRole(role) },
                                    label = { Text(role) }
                                )
                            }
                        }
                    }

                    if (summary.availableModels.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Modelo de Aeronave", style = MaterialTheme.typography.labelLarge)
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            summary.availableModels.forEach { model ->
                                FilterChip(
                                    selected = filter.selectedModels.contains(model),
                                    onClick = { onToggleModel(model) },
                                    label = { Text(model) }
                                )
                            }
                        }
                    }

                    if (summary.availableRegistrations.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(12.dp))
                        Text("Matrícula da Aeronave", style = MaterialTheme.typography.labelLarge)
                        Spacer(modifier = Modifier.height(4.dp))
                        var regDropdownExpanded by remember { mutableStateOf(false) }
                        val selectedRegDisplay = summary.availableRegistrations
                            .firstOrNull { it.normalized == filter.selectedRegistrationNormalized }
                            ?.display
                            ?: "Todas as matrículas"
                        ExposedDropdownMenuBox(
                            expanded = regDropdownExpanded,
                            onExpandedChange = { regDropdownExpanded = it }
                        ) {
                            OutlinedTextField(
                                value = selectedRegDisplay,
                                onValueChange = {},
                                readOnly = true,
                                singleLine = true,
                                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = regDropdownExpanded) },
                                modifier = Modifier
                                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable)
                                    .fillMaxWidth()
                            )
                            ExposedDropdownMenu(
                                expanded = regDropdownExpanded,
                                onDismissRequest = { regDropdownExpanded = false }
                            ) {
                                DropdownMenuItem(
                                    text = { Text("Todas as matrículas") },
                                    onClick = {
                                        regDropdownExpanded = false
                                        onSelectRegistration(null)
                                    }
                                )
                                summary.availableRegistrations.forEach { option ->
                                    DropdownMenuItem(
                                        text = { Text(option.display, fontFamily = FontFamily.Monospace) },
                                        onClick = {
                                            regDropdownExpanded = false
                                            onSelectRegistration(option.normalized)
                                        }
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Breakdown by Model
        if (summary.byModel.isNotEmpty()) {
            item {
                BreakdownCard(
                    title = "Horas por Modelo",
                    items = summary.byModel,
                    showDecimal = showDecimalTotal,
                    onToggleUnit = { showDecimalTotal = !showDecimalTotal }
                )
            }
        }

        // Breakdown by Role
        if (summary.byRole.isNotEmpty()) {
            item {
                BreakdownCard(
                    title = "Horas por Função",
                    items = summary.byRole,
                    showDecimal = showDecimalTotal,
                    onToggleUnit = { showDecimalTotal = !showDecimalTotal }
                )
            }
        }
    }

    if (showVorDialog) {
        ManualVorCheckDialog(
            initialRegistration = vorDialogPrefillReg.orEmpty(),
            onDismiss = { showVorDialog = false },
            onSave = { reg, dateIso, approved, details ->
                showVorDialog = false
                onSaveManualVorCheck(reg, dateIso, approved, details)
            }
        )
    }
}

@Composable
private fun MetricPill(label: String, value: String) {
    Column {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f),
            maxLines = 1,
            softWrap = false
        )
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium.copy(
                fontFamily = FontFamily.Monospace,
                fontWeight = FontWeight.SemiBold
            ),
            color = MaterialTheme.colorScheme.onPrimary,
            maxLines = 1,
            softWrap = false
        )
    }
}

@Composable
private fun BreakdownCard(
    title: String,
    items: List<com.flightlogger.app.domain.model.DashboardBreakdownItem>,
    showDecimal: Boolean,
    onToggleUnit: () -> Unit
) {
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggleUnit)
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold
            )
            Spacer(modifier = Modifier.height(8.dp))
            items.forEachIndexed { index, item ->
                if (index > 0) {
                    HorizontalDivider(modifier = Modifier.padding(vertical = 6.dp))
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = item.label,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.Medium
                        )
                        Text(
                            text = "${item.flightsCount} voo(s)",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Text(
                        text = formatMinutesDisplay(item.minutes, showDecimal),
                        style = MaterialTheme.typography.titleSmall.copy(
                            fontFamily = FontFamily.Monospace,
                            fontWeight = FontWeight.Bold
                        ),
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
        }
    }
}

@Composable
private fun AircraftStatusRow(
    status: AircraftHealthStatus,
    onUpdateVor: () -> Unit,
    onToggleMute: () -> Unit
) {
    val flightColors = LocalFlightColors.current
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = listOfNotNull(status.registration, status.model).joinToString(" · "),
                style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                fontWeight = FontWeight.Bold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = onUpdateVor) {
                    Text(
                        text = if (status.latestVorCheck == null) "Lançar VOR" else "Atualizar VOR",
                        maxLines = 1,
                        softWrap = false
                    )
                }
                IconButton(onClick = onToggleMute, modifier = Modifier.size(32.dp)) {
                    Icon(
                        Icons.Default.NotificationsOff,
                        contentDescription = "Silenciar aeronave",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }

        status.latestVorCheck?.let { vor ->
            val days = status.vorDaysRemaining
            val (bg, fg, label) = when (status.vorSeverity) {
                AlertSeverity.CRITICAL -> {
                    val txt = if (!vor.isApprovedForIfr) "VOR Reprovado IFR"
                    else "VOR Vencido (${-(days ?: 0)}d)"
                    Triple(MaterialTheme.colorScheme.errorContainer, MaterialTheme.colorScheme.onErrorContainer, txt)
                }
                AlertSeverity.WARNING -> {
                    val txt = if (days == 0L) "VOR Vence HOJE" else "VOR Vence em ${days}d"
                    Triple(flightColors.warningContainer, flightColors.onWarningContainer, txt)
                }
                else -> Triple(
                    flightColors.successContainer,
                    flightColors.onSuccessContainer,
                    "VOR Aprovado IFR (${days ?: 30}d)"
                )
            }

            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.Default.Radio, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Check VOR",
                            style = MaterialTheme.typography.bodySmall,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusPill(text = label, containerColor = bg, contentColor = fg)
                }
                Column(modifier = Modifier.padding(start = 22.dp)) {
                    Text(
                        text = "Realizado: ${FlightTimeCalculator.formatIsoDateBr(vor.checkDate)} · Vence: ${FlightTimeCalculator.formatIsoDateBr(vor.expirationDate)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    vor.details?.takeIf { it.isNotBlank() }?.let { det ->
                        Text(
                            text = det,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        }

        status.maintenanceRemainingHours?.let { rem ->
            val (bg, fg) = when (status.maintenanceSeverity) {
                AlertSeverity.CRITICAL -> MaterialTheme.colorScheme.errorContainer to MaterialTheme.colorScheme.onErrorContainer
                AlertSeverity.WARNING -> flightColors.warningContainer to flightColors.onWarningContainer
                else -> MaterialTheme.colorScheme.surfaceVariant to MaterialTheme.colorScheme.onSurfaceVariant
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Build, contentDescription = null, tint = fg, modifier = Modifier.size(15.dp))
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Manutenção (${status.maintenanceNextType ?: "Próx."})",
                        style = MaterialTheme.typography.bodySmall
                    )
                }
                Spacer(modifier = Modifier.width(8.dp))
                StatusPill(
                    text = String.format(Locale.US, "%.1f h disp.", rem),
                    containerColor = bg,
                    contentColor = fg
                )
            }
        }

        status.airframeTotalHours?.let { totalAirframe ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        Icons.Default.Schedule,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = String.format(Locale.US, "Total de célula: %.1f H", totalAirframe),
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            }
        }

        if (status.averageFuelBurnLph != null || status.hasFuelRecords) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Icon(
                        Icons.Default.LocalGasStation,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.size(15.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (status.averageFuelBurnLph != null) {
                            val blocoWord = if (status.fuelBlockCount == 1) "bloco" else "blocos"
                            "Consumo médio (${status.fuelWindowDays}d · ${status.fuelBlockCount} $blocoWord)"
                        } else {
                            "Consumo médio (${status.fuelWindowDays}d): sem blocos sem abastecimento"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (status.averageFuelBurnLph != null) {
                            MaterialTheme.colorScheme.onSurface
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                }
                status.averageFuelBurnLph?.let { avgLph ->
                    Spacer(modifier = Modifier.width(8.dp))
                    StatusPill(
                        text = String.format(Locale.US, "%.1f L/h", avgLph),
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                }
            }
        }
    }
}

@Composable
private fun ManualVorCheckDialog(
    initialRegistration: String,
    onDismiss: () -> Unit,
    onSave: (String, String, Boolean, String?) -> Unit
) {
    var reg by remember { mutableStateOf(initialRegistration) }
    var dateIso by remember { mutableStateOf(LocalDate.now().toString()) }
    var approved by remember { mutableStateOf(true) }
    var details by remember { mutableStateOf("") }
    val expPreview = remember(dateIso) {
        runCatching {
            FlightTimeCalculator.formatIsoDateBr(AircraftHealthEvaluator.computeVorExpirationDate(dateIso))
        }.getOrDefault("-")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Registrar Check VOR") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FlightTextField(
                    value = reg,
                    onValueChange = { reg = it.uppercase() },
                    label = "Matrícula",
                    placeholder = "Ex.: PR-AIM",
                    modifier = Modifier.fillMaxWidth()
                )
                FlightTextField(
                    value = dateIso,
                    onValueChange = { dateIso = it },
                    label = "Data do teste (AAAA-MM-DD)",
                    modifier = Modifier.fillMaxWidth()
                )
                Text(
                    text = "Vencimento (30 dias): $expPreview",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.secondary
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Aprovado para operação IFR",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.weight(1f)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Switch(checked = approved, onCheckedChange = { approved = it })
                }
                FlightTextField(
                    value = details,
                    onValueChange = { details = it },
                    label = "Detalhes (opcional)",
                    placeholder = "Sinal BHZ 117.7, radial 130, erro -1°",
                    singleLine = false,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(onClick = { onSave(reg, dateIso, approved, details) }) {
                Text("Salvar")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Cancelar") }
        }
    )
}
