package com.flightlogger.app.ui.log

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.domain.model.FlightRecord
import com.flightlogger.app.ui.LogCivFilter
import com.flightlogger.app.ui.components.CivStatusBadge
import com.flightlogger.app.ui.components.StatusPill
import com.flightlogger.app.ui.components.ToggleableDurationChip
import com.flightlogger.app.ui.theme.LocalFlightColors
import java.util.Locale

@Composable
fun FlightLogScreen(
    flights: List<FlightRecord>,
    searchQuery: String,
    civFilter: LogCivFilter,
    onSearchQueryChange: (String) -> Unit,
    onCivFilterChange: (LogCivFilter) -> Unit,
    onSelectFlight: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val (pendingCount, missingLogbookCount, otherCanacCount) = remember(flights) {
        var pending = 0
        var missing = 0
        var other = 0
        for (f in flights) {
            if (f.isUserFlight() && !f.isCivRegistered) pending++
            if (f.isCivRegistered && f.hasMissingLogbookData()) missing++
            if (f.isOtherCanacFlight) other++
        }
        Triple(pending, missing, other)
    }
    val filtered = remember(flights, searchQuery, civFilter) {
        val q = searchQuery.trim().lowercase(Locale.getDefault())
        flights.filter { f ->
            val statusOk = when (civFilter) {
                LogCivFilter.ALL -> true
                LogCivFilter.PENDING_CIV -> f.isUserFlight() && !f.isCivRegistered
                LogCivFilter.REGISTERED_CIV -> f.isCivRegistered
                LogCivFilter.MISSING_LOGBOOK -> f.isCivRegistered && f.hasMissingLogbookData()
                LogCivFilter.OTHER_CANAC -> f.isOtherCanacFlight
            }
            if (!statusOk) return@filter false
            if (q.isEmpty()) return@filter true
            f.originIcao.lowercase().contains(q) ||
                f.destinationIcao.lowercase().contains(q) ||
                f.aircraftRegistration.lowercase().contains(q) ||
                f.aircraftModel.lowercase().contains(q) ||
                f.roleName.lowercase().contains(q) ||
                f.date.contains(q) ||
                f.observations.orEmpty().lowercase().contains(q)
        }
    }

    Column(modifier = modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp)
        ) {
            var isSearchFocused by remember { mutableStateOf(false) }
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = Color.Transparent,
                border = BorderStroke(
                    width = if (isSearchFocused) 1.5.dp else 1.dp,
                    color = if (isSearchFocused) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    BasicTextField(
                        value = searchQuery,
                        onValueChange = onSearchQueryChange,
                        singleLine = true,
                        maxLines = 1,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                        modifier = Modifier
                            .weight(1f)
                            .onFocusChanged { isSearchFocused = it.isFocused },
                        decorationBox = { innerTextField ->
                            Box(
                                modifier = Modifier.fillMaxWidth(),
                                contentAlignment = Alignment.CenterStart
                            ) {
                                if (searchQuery.isEmpty()) {
                                    Text(
                                        text = "Buscar ICAO, matrícula, modelo, data...",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        softWrap = false,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                innerTextField()
                            }
                        }
                    )
                    if (searchQuery.isNotEmpty()) {
                        Spacer(modifier = Modifier.width(4.dp))
                        IconButton(
                            onClick = { onSearchQueryChange("") },
                            modifier = Modifier.size(28.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = "Limpar busca",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }
            Spacer(modifier = Modifier.height(8.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.horizontalScroll(rememberScrollState())
            ) {
                FilterChip(
                    selected = civFilter == LogCivFilter.ALL,
                    onClick = { onCivFilterChange(LogCivFilter.ALL) },
                    label = { Text("Todos (${flights.size})") }
                )
                FilterChip(
                    selected = civFilter == LogCivFilter.MISSING_LOGBOOK,
                    onClick = { onCivFilterChange(LogCivFilter.MISSING_LOGBOOK) },
                    label = { Text("Sem diário ($missingLogbookCount)") }
                )
                FilterChip(
                    selected = civFilter == LogCivFilter.PENDING_CIV,
                    onClick = { onCivFilterChange(LogCivFilter.PENDING_CIV) },
                    label = { Text("Pendentes CIV ($pendingCount)") }
                )
                FilterChip(
                    selected = civFilter == LogCivFilter.REGISTERED_CIV,
                    onClick = { onCivFilterChange(LogCivFilter.REGISTERED_CIV) },
                    label = { Text("CIV ✓") }
                )
                if (otherCanacCount > 0) {
                    FilterChip(
                        selected = civFilter == LogCivFilter.OTHER_CANAC,
                        onClick = { onCivFilterChange(LogCivFilter.OTHER_CANAC) },
                        label = { Text("Outros CANAC ($otherCanacCount)") }
                    )
                }
            }
        }

        if (filtered.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Text(
                    text = "Nenhum voo encontrado",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = "Use o botão + abaixo para fotografar seu diário de bordo, importar um XLT da CIV ou lançar manualmente.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(filtered, key = { it.id }) { flight ->
                    FlightLogCard(flight = flight, onClick = { onSelectFlight(flight.id) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FlightLogCard(
    flight: FlightRecord,
    onClick: () -> Unit
) {
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                val route = if (flight.originIcao.isBlank() && flight.destinationIcao.isBlank()) {
                    "Simulador (${flight.habilitacao ?: "IFRA"})"
                } else {
                    "${flight.originIcao} → ${flight.destinationIcao}"
                }
                Text(
                    text = route,
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontFamily = FontFamily.Monospace,
                        fontWeight = FontWeight.Bold
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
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

            Spacer(modifier = Modifier.height(4.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = listOfNotNull(
                        FlightTimeCalculator.formatIsoDateBr(flight.date),
                        flight.aircraftRegistration.takeIf { it.isNotBlank() },
                        flight.aircraftModel.takeIf { it.isNotBlank() },
                        if (flight.logbookPageNumber != null || flight.logbookLineNumber != null) {
                            "Pág. ${flight.logbookPageNumber ?: "-"} · L${flight.logbookLineNumber?.toString()?.padStart(2, '0') ?: "-"}"
                        } else null
                    ).joinToString(" · "),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "${flight.landings} pouso(s)",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    softWrap = false
                )
            }

            Spacer(modifier = Modifier.height(4.dp))
            val isGroundInstructor = flight.isNonCountedGroundInstructor()
            val roleDisplay = if (isGroundInstructor) {
                "${flight.roleName} · Não computado nas horas"
            } else {
                flight.roleName
            }
            Text(
                text = roleDisplay,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = if (isGroundInstructor) MaterialTheme.colorScheme.onSurfaceVariant
                else MaterialTheme.colorScheme.secondary
            )

            if (flight.engineStartUtc != null || flight.takeoffUtc != null) {
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Acion: ${flight.engineStartUtc ?: "--"} · Dec: ${flight.takeoffUtc ?: "--"} · Pouso: ${flight.landingUtc ?: "--"} · Corte: ${flight.engineCutoffUtc ?: "--"}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(8.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                ToggleableDurationChip("TOTAL", flight.totalDuration)
                if ((flight.dayDuration.minutes ?: 0) > 0) {
                    ToggleableDurationChip("DIU", flight.dayDuration)
                }
                if ((flight.nightDuration.minutes ?: 0) > 0) {
                    ToggleableDurationChip("NOT", flight.nightDuration)
                }
                if ((flight.vfrDuration.minutes ?: 0) > 0) {
                    ToggleableDurationChip("VFR", flight.vfrDuration)
                }
                if ((flight.ifrRealDuration.minutes ?: 0) > 0) {
                    ToggleableDurationChip("IFR-R", flight.ifrRealDuration)
                }
                if ((flight.ifrHoodDuration.minutes ?: 0) > 0) {
                    ToggleableDurationChip("Capota", flight.ifrHoodDuration)
                }
                if ((flight.navigationDuration.minutes ?: 0) > 0) {
                    ToggleableDurationChip("Naveg.", flight.navigationDuration)
                }
                if ((flight.simulatorDuration.minutes ?: 0) > 0) {
                    ToggleableDurationChip("Sim.", flight.simulatorDuration)
                }
            }

            if (flight.navigationMiles != null || flight.maintenanceRemainingHours != null) {
                val flightColors = LocalFlightColors.current
                Spacer(modifier = Modifier.height(8.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    if (flight.navigationMiles != null) {
                        Text(
                            text = String.format(Locale.US, "Distância: %.2f NM", flight.navigationMiles),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                    flight.maintenanceRemainingHours?.let { rem ->
                        val lowMaint = rem <= 10.0
                        Spacer(modifier = Modifier.width(8.dp))
                        Surface(
                            shape = RoundedCornerShape(8.dp),
                            color = if (lowMaint) flightColors.warningContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    Icons.Default.Build,
                                    contentDescription = null,
                                    tint = if (lowMaint) flightColors.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    modifier = Modifier.size(12.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = String.format(
                                        Locale.US,
                                        "Manut. (%s): %.1fh disp.",
                                        flight.maintenanceNextType ?: "Próx",
                                        rem
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    color = if (lowMaint) flightColors.onWarningContainer else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    softWrap = false
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
