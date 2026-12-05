package com.flightlogger.app.ui.review

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.flightlogger.app.domain.logic.CivDeletionCandidate
import com.flightlogger.app.domain.logic.CivDeletionReason
import com.flightlogger.app.domain.logic.CivMergeCandidate
import com.flightlogger.app.domain.logic.CivReconciliationPlan
import com.flightlogger.app.domain.logic.FlightTimeCalculator
import com.flightlogger.app.ui.components.InfoLine
import com.flightlogger.app.ui.components.StatusPill
import com.flightlogger.app.ui.theme.LocalFlightColors

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CivReconciliationScreen(
    plan: CivReconciliationPlan,
    onBack: () -> Unit,
    onToggleDeletion: (Int, Boolean) -> Unit,
    onToggleMergeImport: (Int, Boolean) -> Unit,
    onToggleMergeLinkMode: (Int, Boolean) -> Unit,
    onConfirm: () -> Unit
) {
    val (selectedDeletes, selectedMerges, mergesWithWarnings) = remember(plan) {
        Triple(
            plan.deletions.count { it.selectedForDeletion },
            plan.mergesWithLocalFlights.count { it.selectedForImport },
            plan.mergesWithLocalFlights.count { it.selectedForImport && it.selectedToMerge && it.warnings.isNotEmpty() }
        )
    }
    val newCount = plan.brandNewCivFlights.size

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Reconciliação da CIV (XLT)") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancelar")
                    }
                }
            )
        }
    ) { innerPadding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                Card(
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f)
                    ),
                    shape = RoundedCornerShape(16.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "Resumo da Comparação (XLT × App)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        InfoLine("Já idênticos no app", "${plan.alreadyUpToDateCount}")
                        InfoLine("Excluídos da CIV para remover", "${plan.deletions.size}")
                        InfoLine("Vinculados ao Diário / Validação", "${plan.mergesWithLocalFlights.size}")
                        InfoLine("Novos voos CADASTRADOS", "$newCount")
                        if (mergesWithWarnings > 0) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "⚠ $mergesWithWarnings voo(s) vinculado(s) possuem divergência entre o diário e a CIV oficial — confira abaixo antes de aplicar.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            if (plan.deletions.isNotEmpty()) {
                item {
                    Text(
                        text = "Excluídos da CIV (${plan.deletions.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.error
                    )
                }
                itemsIndexed(
                    items = plan.deletions,
                    key = { index, item -> "del_${item.existingFlight.id}_$index" }
                ) { idx, item ->
                    CivDeletionCandidateCard(
                        candidate = item,
                        onToggle = { checked -> onToggleDeletion(idx, checked) }
                    )
                }
            }

            if (plan.mergesWithLocalFlights.isNotEmpty()) {
                item {
                    Text(
                        text = "Vinculados ao Diário & Validação (${plan.mergesWithLocalFlights.size})",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.secondary
                    )
                }
                itemsIndexed(
                    items = plan.mergesWithLocalFlights,
                    key = { index, item -> "merge_${item.localFlight.id}_$index" }
                ) { idx, item ->
                    CivMergeCandidateCard(
                        candidate = item,
                        onToggleImport = { checked -> onToggleMergeImport(idx, checked) },
                        onToggleLinkMode = { mergeWithLocal -> onToggleMergeLinkMode(idx, mergeWithLocal) }
                    )
                }
            }

            if (plan.brandNewCivFlights.isNotEmpty()) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Novos voos CADASTRADOS a inserir ($newCount)",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold
                            )
                            plan.brandNewCivFlights.take(5).forEach { f ->
                                Text(
                                    text = "• ${FlightTimeCalculator.formatIsoDateBr(f.date)} · ${f.aircraftRegistration} · ${f.originIcao}→${f.destinationIcao} (${FlightTimeCalculator.formatMinutesToHhmm(f.effectiveTotalMinutes())})",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            if (newCount > 5) {
                                Text(
                                    text = "... e mais ${newCount - 5} voo(s).",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            item {
                Spacer(modifier = Modifier.height(4.dp))
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = onBack,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .defaultMinSize(minHeight = 52.dp)
                    ) {
                        Text(
                            text = "Cancelar",
                            textAlign = TextAlign.Center,
                            maxLines = 1
                        )
                    }
                    Button(
                        onClick = onConfirm,
                        enabled = selectedDeletes > 0 || selectedMerges > 0 || newCount > 0,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 10.dp),
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight()
                            .defaultMinSize(minHeight = 52.dp)
                    ) {
                        Icon(
                            Icons.Default.Check,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Confirmar Reconciliação",
                            textAlign = TextAlign.Center,
                            maxLines = 2
                        )
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }
        }
    }
}

@Composable
private fun CivDeletionCandidateCard(
    candidate: CivDeletionCandidate,
    onToggle: (Boolean) -> Unit
) {
    val f = candidate.existingFlight
    val flightColors = LocalFlightColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Checkbox(
                        checked = candidate.selectedForDeletion,
                        onCheckedChange = onToggle
                    )
                    Column {
                        Text(
                            text = "${f.originIcao} → ${f.destinationIcao}",
                            style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "${FlightTimeCalculator.formatIsoDateBr(f.date)} · ${f.aircraftRegistration} · ${FlightTimeCalculator.formatMinutesToHhmm(f.effectiveTotalMinutes())} · ${f.roleName}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
                Spacer(modifier = Modifier.width(12.dp))
                Surface(
                    shape = RoundedCornerShape(50),
                    color = MaterialTheme.colorScheme.errorContainer
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Default.Delete,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(13.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            text = if (candidate.reason == CivDeletionReason.EXCLUSION_STATUS_IN_XLT) {
                                "Exclusão na CIV"
                            } else {
                                "Ausente no XLT"
                            },
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                }
            }
            if (candidate.transfersLogbookData) {
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = flightColors.successContainer
                ) {
                    Text(
                        text = "Dados extras do diário (horários/combustível/linha) serão transferidos para o voo corrigido da CIV.",
                        style = MaterialTheme.typography.labelSmall,
                        color = flightColors.onSuccessContainer,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
                    )
                }
            } else if (candidate.reason == CivDeletionReason.MISSING_FROM_XLT) {
                Text(
                    text = "Não encontrado no XLT importado. Se você exportou um XLT filtrado por período, desmarque para manter no app.",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun CivMergeCandidateCard(
    candidate: CivMergeCandidate,
    onToggleImport: (Boolean) -> Unit,
    onToggleLinkMode: (Boolean) -> Unit
) {
    val xlt = candidate.xltFlight
    val local = candidate.localFlight
    val flightColors = LocalFlightColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                    Checkbox(
                        checked = candidate.selectedForImport,
                        onCheckedChange = onToggleImport
                    )
                    Text(
                        text = "${xlt.originIcao} → ${xlt.destinationIcao}",
                        style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                StatusPill(
                    text = when {
                        !candidate.selectedToMerge -> "Inserir separado"
                        candidate.fromDeletedCivTransfer -> "Transferir Diário"
                        else -> "Vincular & Validar"
                    },
                    containerColor = if (candidate.selectedToMerge) MaterialTheme.colorScheme.secondaryContainer else flightColors.warningContainer,
                    contentColor = if (candidate.selectedToMerge) MaterialTheme.colorScheme.onSecondaryContainer else flightColors.onWarningContainer
                )
            }

            Text(
                text = "${FlightTimeCalculator.formatIsoDateBr(xlt.date)} · ${xlt.aircraftRegistration} (${xlt.aircraftModel}) · CIV Oficial: ${FlightTimeCalculator.formatMinutesToHhmm(xlt.effectiveTotalMinutes())} · ${xlt.roleName} · ${xlt.landings} pouso(s)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )

            if (local.hasLogbookClockTimes()) {
                Text(
                    text = "Diário local: Acion. ${local.engineStartUtc ?: "--"} · Decol. ${local.takeoffUtc ?: "--"} · Pouso ${local.landingUtc ?: "--"} · Corte ${local.engineCutoffUtc ?: "--"} · Total diário ${FlightTimeCalculator.formatMinutesToHhmm(local.effectiveTotalMinutes())}",
                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.secondary
                )
            }

            if (candidate.selectedToMerge) {
                if (candidate.warnings.isNotEmpty()) {
                    val hasCritical = candidate.warnings.any { it.isCritical }
                    val bg = if (hasCritical) MaterialTheme.colorScheme.errorContainer else flightColors.warningContainer
                    val fg = if (hasCritical) MaterialTheme.colorScheme.onErrorContainer else flightColors.onWarningContainer
                    Card(
                        colors = CardDefaults.cardColors(containerColor = bg),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.Warning, contentDescription = null, tint = fg, modifier = Modifier.size(16.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = "Divergência entre Diário e CIV (prevalece a CIV oficial)",
                                    style = MaterialTheme.typography.labelMedium,
                                    fontWeight = FontWeight.Bold,
                                    color = fg
                                )
                            }
                            candidate.warnings.forEach { w ->
                                Text(
                                    text = "• ${w.message}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = fg
                                )
                            }
                        }
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Check, contentDescription = null, tint = flightColors.success, modifier = Modifier.size(15.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (candidate.fromDeletedCivTransfer) {
                                "Horários do diário anterior conferem com o novo lançamento da CIV"
                            } else {
                                "Horários e totais do diário conferem com a CIV"
                            },
                            style = MaterialTheme.typography.labelSmall,
                            color = flightColors.success,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            if (!candidate.fromDeletedCivTransfer) {
                HorizontalDivider()
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End
                ) {
                    TextButton(onClick = { onToggleLinkMode(!candidate.selectedToMerge) }) {
                        Icon(
                            if (candidate.selectedToMerge) Icons.Default.LinkOff else Icons.Default.Link,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(
                            if (candidate.selectedToMerge) "Não mesclar (inserir voo da CIV separado)"
                            else "Vincular e mesclar com voo pendente do diário"
                        )
                    }
                }
            }
        }
    }
}
