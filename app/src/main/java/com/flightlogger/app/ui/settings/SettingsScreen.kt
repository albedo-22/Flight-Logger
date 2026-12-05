package com.flightlogger.app.ui.settings

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.SettingsBrightness
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.flightlogger.app.data.remote.DriveBackupFile
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.BackupFrequency
import com.flightlogger.app.domain.model.BackupNetworkPolicy
import com.flightlogger.app.domain.model.CalculationBase
import com.flightlogger.app.domain.model.ThemeMode
import com.flightlogger.app.ui.components.FlightTextField

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    settings: AppSettings,
    civImportedCount: Int,
    driveBusy: Boolean,
    localBackupBusy: Boolean,
    driveBackups: List<DriveBackupFile>?,
    onSaveSettings: (AppSettings) -> Unit,
    onRegisterSaveAction: ((() -> Unit)?) -> Unit,
    onThemeModeChange: (ThemeMode) -> Unit,
    onDeleteCivImports: () -> Unit,
    onImportCivXlt: () -> Unit,
    onRequestNotificationPermissionIfNeeded: () -> Unit,
    onPickLocalBackupFolder: () -> Unit,
    onRunLocalBackupNow: () -> Unit,
    onRestoreLatestLocalBackup: () -> Unit,
    onImportOtherJsonBackup: () -> Unit,
    onDriveBackupUpload: () -> Unit,
    onDriveBackupRestoreList: () -> Unit,
    onSelectDriveBackupToRestore: (DriveBackupFile) -> Unit,
    onDismissDriveBackups: () -> Unit,
    modifier: Modifier = Modifier
) {
    var canac by remember(settings.canac) { mutableStateOf(settings.canac) }
    var calcBase by remember(settings.calculationBase) { mutableStateOf(settings.calculationBase) }
    var geminiKey by remember(settings.geminiApiKey) { mutableStateOf(settings.geminiApiKey) }
    var geminiModel by remember(settings.geminiModel) { mutableStateOf(settings.geminiModel) }
    var showSecrets by remember { mutableStateOf(false) }

    var backupFrequency by remember(settings.backupFrequency) { mutableStateOf(settings.backupFrequency) }
    var networkPolicy by remember(settings.backupNetworkPolicy) { mutableStateOf(settings.backupNetworkPolicy) }
    var autoLocalEnabled by remember(settings.autoBackupLocalEnabled) { mutableStateOf(settings.autoBackupLocalEnabled) }
    var autoDriveEnabled by remember(settings.autoBackupDriveEnabled) { mutableStateOf(settings.autoBackupDriveEnabled) }
    var vorAlertDaysText by remember(settings.vorAlertDaysBefore) { mutableStateOf(settings.vorAlertDaysBefore.toString()) }
    var maintAlertHoursText by remember(settings.maintenanceAlertHoursThreshold) {
        mutableStateOf(String.format(java.util.Locale.US, "%.1f", settings.maintenanceAlertHoursThreshold))
    }
    var fuelAvgWindowText by remember(settings.fuelAvgWindowDays) {
        mutableStateOf(settings.fuelAvgWindowDays.toString())
    }
    var showDeleteCivConfirm by remember { mutableStateOf(false) }

    val currentSaveAction by rememberUpdatedState {
        onRequestNotificationPermissionIfNeeded()
        onSaveSettings(
            settings.copy(
                canac = canac.trim(),
                calculationBase = calcBase,
                geminiApiKey = geminiKey.trim(),
                geminiModel = geminiModel.trim().ifEmpty { "gemini-4-hydrogen" },
                backupFrequency = backupFrequency,
                backupNetworkPolicy = networkPolicy,
                autoBackupLocalEnabled = autoLocalEnabled,
                autoBackupDriveEnabled = autoDriveEnabled,
                vorAlertDaysBefore = (vorAlertDaysText.toIntOrNull() ?: 5).coerceIn(1, 30),
                maintenanceAlertHoursThreshold = (maintAlertHoursText.replace(",", ".").toDoubleOrNull() ?: 10.0).coerceAtLeast(0.0),
                fuelAvgWindowDays = (fuelAvgWindowText.toIntOrNull() ?: 30).coerceIn(1, 3650)
            )
        )
    }

    DisposableEffect(Unit) {
        onRegisterSaveAction { currentSaveAction() }
        onDispose { onRegisterSaveAction(null) }
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Perfil do Piloto",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    FlightTextField(
                        value = canac,
                        onValueChange = { canac = it.filter { ch -> ch.isDigit() } },
                        label = "Código CANAC (obrigatório)",
                        placeholder = "Ex.: 314238",
                        supportingText = {
                            Text("Apenas voos com este CANAC contam nas suas horas no Dashboard. Voos de outros CANACs também podem ser salvos para cálculo de célula, manutenção e combustível.")
                        },
                        isError = canac.isBlank(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Aparência",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Escolha o tema do aplicativo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val themeOptions = listOf(
                        Triple(ThemeMode.SYSTEM, "Sistema", Icons.Default.SettingsBrightness),
                        Triple(ThemeMode.LIGHT, "Claro", Icons.Default.LightMode),
                        Triple(ThemeMode.DARK, "Escuro", Icons.Default.DarkMode)
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        themeOptions.forEach { (mode, label, icon) ->
                            ThemeOptionTile(
                                label = label,
                                icon = icon,
                                selected = settings.themeMode == mode,
                                onClick = { onThemeModeChange(mode) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "Base de Cálculo dos Tempos",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Usada para calcular Diurno, Noturno, VFR e IFR quando em branco na foto. O campo TOTAL é sempre Acionamento → Corte e Navegação é sempre Decolagem → Pouso.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { calcBase = CalculationBase.ENGINE_START_TO_CUTOFF }
                    ) {
                        RadioButton(
                            selected = calcBase == CalculationBase.ENGINE_START_TO_CUTOFF,
                            onClick = { calcBase = CalculationBase.ENGINE_START_TO_CUTOFF }
                        )
                        Text("Acionamento ao Corte (Padrão)")
                    }
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { calcBase = CalculationBase.TAKEOFF_TO_LANDING }
                    ) {
                        RadioButton(
                            selected = calcBase == CalculationBase.TAKEOFF_TO_LANDING,
                            onClick = { calcBase = CalculationBase.TAKEOFF_TO_LANDING }
                        )
                        Text("Decolagem ao Pouso")
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Inteligência Artificial (Gemini Vision)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold
                        )
                        IconButton(onClick = { showSecrets = !showSecrets }) {
                            Icon(
                                if (showSecrets) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                contentDescription = "Mostrar/Ocultar chaves"
                            )
                        }
                    }

                    val visual = if (showSecrets) VisualTransformation.None else PasswordVisualTransformation()

                    FlightTextField(
                        value = geminiKey,
                        onValueChange = { geminiKey = it },
                        label = "Gemini API Key",
                        placeholder = "Cole sua chave da API do Google AI Studio",
                        supportingText = {
                            Text("Armazenada criptografada no Android Keystore (AES-256) apenas neste dispositivo. Não é salva nos backups.")
                        },
                        visualTransformation = visual,
                        modifier = Modifier.fillMaxWidth()
                    )
                    FlightTextField(
                        value = geminiModel,
                        onValueChange = { geminiModel = it },
                        label = "Modelo Gemini",
                        modifier = Modifier.fillMaxWidth()
                    )
                    Text(
                        text = "Integração DECEA (nascer/pôr do sol e coordenadas): configurada internamente no aplicativo.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }

        // Auto-backup schedule card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Backup Automático Periódico",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Mantém sempre um único arquivo mais recente (local e no Drive), protegido contra queda de conexão (staging + verificação MD5). Pula o envio se não houver alterações e notifica apenas em caso de falha ou reautorização.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )

                    Text("Frequência", style = MaterialTheme.typography.labelLarge)
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        val options = listOf(
                            BackupFrequency.DISABLED to "Desativado",
                            BackupFrequency.DAILY to "Diário",
                            BackupFrequency.WEEKLY to "Semanal",
                            BackupFrequency.MONTHLY to "Mensal"
                        )
                        options.forEach { (freq, label) ->
                            FilterChip(
                                selected = backupFrequency == freq,
                                onClick = {
                                    backupFrequency = freq
                                    if (freq != BackupFrequency.DISABLED) {
                                        onRequestNotificationPermissionIfNeeded()
                                    }
                                },
                                label = { Text(label) }
                            )
                        }
                    }

                    if (backupFrequency != BackupFrequency.DISABLED) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Backup Local automático (JSON único)",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = autoLocalEnabled,
                                onCheckedChange = { autoLocalEnabled = it }
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Backup no Google Drive automático",
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Switch(
                                checked = autoDriveEnabled,
                                onCheckedChange = { autoDriveEnabled = it }
                            )
                        }

                        if (autoDriveEnabled) {
                            Text("Rede permitida para o Google Drive", style = MaterialTheme.typography.labelLarge)
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { networkPolicy = BackupNetworkPolicy.WIFI_ONLY }
                            ) {
                                RadioButton(
                                    selected = networkPolicy == BackupNetworkPolicy.WIFI_ONLY,
                                    onClick = { networkPolicy = BackupNetworkPolicy.WIFI_ONLY }
                                )
                                Text("Somente Wi-Fi")
                            }
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { networkPolicy = BackupNetworkPolicy.WIFI_AND_MOBILE }
                            ) {
                                RadioButton(
                                    selected = networkPolicy == BackupNetworkPolicy.WIFI_AND_MOBILE,
                                    onClick = { networkPolicy = BackupNetworkPolicy.WIFI_AND_MOBILE }
                                )
                                Text("Wi-Fi e Dados Móveis")
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Aeronaves, Alertas e Consumo",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "O Check VOR tem validade de 30 dias (RBAC 91.171). Configure quando deseja receber notificações de vencimento próximo e a janela de dias para o consumo médio.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        FlightTextField(
                            value = vorAlertDaysText,
                            onValueChange = { vorAlertDaysText = it.filter { ch -> ch.isDigit() } },
                            label = "VOR (dias antes)",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                            modifier = Modifier.weight(1f)
                        )
                        FlightTextField(
                            value = maintAlertHoursText,
                            onValueChange = { maintAlertHoursText = it },
                            label = "Manut. (horas)",
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            modifier = Modifier.weight(1f)
                        )
                    }
                    FlightTextField(
                        value = fuelAvgWindowText,
                        onValueChange = { fuelAvgWindowText = it.filter { ch -> ch.isDigit() } },
                        label = "Consumo médio (últimos X dias)",
                        supportingText = { Text("Padrão: 30 dias (média dos blocos de voos consecutivos sem abastecimento)") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        }

        // Manual & Status Local + Drive Backup Card
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                shape = RoundedCornerShape(16.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = "Backup Local (Arquivo Único JSON)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "Pasta: ${settings.localBackupFolderDisplayName ?: "Pasta interna do app (padrão)"}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    settings.lastLocalBackupAt?.let { at ->
                        Text(
                            text = "Último local: $at · ${settings.lastLocalBackupStatus ?: "-"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    OutlinedButton(
                        onClick = onPickLocalBackupFolder,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.FolderOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Escolher Pasta de Backup Local")
                    }
                    if (localBackupBusy) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Gravando/lendo backup local...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !localBackupBusy,
                            onClick = onRunLocalBackupNow,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Upload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Salvar Agora", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            enabled = !localBackupBusy,
                            onClick = onRestoreLatestLocalBackup,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Restaurar", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                    TextButton(
                        onClick = onImportOtherJsonBackup,
                        modifier = Modifier.align(Alignment.End)
                    ) {
                        Text("Importar outro arquivo .json")
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "Backup no Google Drive (Arquivo Único)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = settings.googleAccountEmail?.let { "Conta vinculada: $it" }
                            ?: "Requer configuração OAuth no Google Cloud Console (veja GOOGLE_DRIVE_SETUP.md).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    settings.lastDriveBackupAt?.let { at ->
                        Text(
                            text = "Último Drive: $at · ${settings.lastDriveBackupStatus ?: "-"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.secondary
                        )
                    }
                    if (driveBusy) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Comunicando com Google Drive...", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = !driveBusy,
                            onClick = onDriveBackupUpload,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.CloudUpload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Enviar Drive", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            enabled = !driveBusy,
                            onClick = onDriveBackupRestoreList,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.CloudDownload, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Restaurar", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

                    Text(
                        text = "Importação da CIV Digital (XLT)",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = "$civImportedCount lançamento(s) importado(s) do arquivo XLT no momento.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            enabled = civImportedCount > 0,
                            onClick = { showDeleteCivConfirm = true },
                            colors = ButtonDefaults.outlinedButtonColors(
                                contentColor = MaterialTheme.colorScheme.error
                            ),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.DeleteForever, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Excluir XLT", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                        OutlinedButton(
                            onClick = onImportCivXlt,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 10.dp),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Importar XLT", maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (showDeleteCivConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteCivConfirm = false },
            title = { Text("Excluir importação da CIV?") },
            text = {
                Text("Isso removerá apenas os $civImportedCount lançamento(s) importados de arquivos XLT para que você possa importar novamente. Voos registrados por foto ou manualmente serão mantidos.")
            },
            confirmButton = {
                Button(
                    colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        showDeleteCivConfirm = false
                        onDeleteCivImports()
                    }
                ) {
                    Text("Excluir")
                }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteCivConfirm = false }) { Text("Cancelar") }
            }
        )
    }

    if (driveBackups != null) {
        AlertDialog(
            onDismissRequest = onDismissDriveBackups,
            title = { Text("Backup no Google Drive") },
            text = {
                if (driveBackups.isEmpty()) {
                    Text("Nenhum backup encontrado.")
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        driveBackups.forEach { file ->
                            Card(
                                onClick = { onSelectDriveBackupToRestore(file) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Text(file.name, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.SemiBold)
                                    Text(file.modifiedTime, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = onDismissDriveBackups) { Text("Fechar") }
            }
        )
    }
}

@Composable
private fun ThemeOptionTile(
    label: String,
    icon: ImageVector,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(12.dp),
        color = if (selected) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        },
        border = BorderStroke(
            width = if (selected) 1.5.dp else 1.dp,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.outline.copy(alpha = 0.4f)
            }
        ),
        modifier = modifier
    ) {
        Column(
            modifier = Modifier.padding(vertical = 12.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Icon(
                imageVector = icon,
                contentDescription = label,
                tint = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                },
                modifier = Modifier.size(22.dp)
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = label,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                color = if (selected) {
                    MaterialTheme.colorScheme.onPrimaryContainer
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}
