package com.flightlogger.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.documentfile.provider.DocumentFile
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Flight
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flightlogger.app.data.media.CameraPhotoStore
import com.flightlogger.app.domain.model.FlightSource
import com.flightlogger.app.domain.model.ThemeMode
import com.flightlogger.app.ui.LogCivFilter
import com.flightlogger.app.ui.MainViewModel
import com.flightlogger.app.ui.ReviewUiState
import com.flightlogger.app.ui.dashboard.DashboardScreen
import com.flightlogger.app.ui.detail.FlightDetailScreen
import com.flightlogger.app.ui.log.FlightLogScreen
import com.flightlogger.app.ui.review.CivReconciliationScreen
import com.flightlogger.app.ui.review.FlightReviewScreen
import com.flightlogger.app.ui.settings.SettingsScreen
import com.flightlogger.app.ui.theme.FlightLoggerTheme

private enum class MainTab(val label: String) {
    DASHBOARD("Dashboard"),
    LOG("Log de Voos"),
    SETTINGS("Configurações")
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val vm: MainViewModel = viewModel()
            val settings by vm.settings.collectAsStateWithLifecycle()
            val darkTheme = when (settings.themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            DisposableEffect(darkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    },
                    navigationBarStyle = if (darkTheme) {
                        SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(
                            android.graphics.Color.TRANSPARENT,
                            android.graphics.Color.TRANSPARENT
                        )
                    }
                )
                onDispose {}
            }
            FlightLoggerTheme(darkTheme = darkTheme) {
                FlightLoggerRoot(vm = vm)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlightLoggerRoot(vm: MainViewModel = viewModel()) {
    val context = LocalContext.current
    val flights by vm.flights.collectAsStateWithLifecycle()
    val aircraftStatuses by vm.aircraftHealthStatuses.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val dashboardFilter by vm.dashboardFilter.collectAsStateWithLifecycle()
    val dashboardSummary by vm.dashboardSummary.collectAsStateWithLifecycle()
    val logSearchQuery by vm.logSearchQuery.collectAsStateWithLifecycle()
    val logCivFilter by vm.logCivFilter.collectAsStateWithLifecycle()
    val reviewState by vm.reviewState.collectAsStateWithLifecycle()
    val civReconciliationPlan by vm.civReconciliationPlan.collectAsStateWithLifecycle()
    val snackbarMsg by vm.snackbarMessage.collectAsStateWithLifecycle()
    val driveBusy by vm.driveBusy.collectAsStateWithLifecycle()
    val localBackupBusy by vm.localBackupBusy.collectAsStateWithLifecycle()
    val driveBackups by vm.driveBackups.collectAsStateWithLifecycle()

    var currentTab by remember { mutableStateOf(MainTab.DASHBOARD) }
    val tabBackStack = remember { mutableStateListOf<MainTab>() }
    var selectedFlightId by remember { mutableStateOf<Long?>(null) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showCanacRequiredDialog by remember { mutableStateOf(false) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var settingsSaveAction by remember { mutableStateOf<(() -> Unit)?>(null) }

    fun navigateToTab(target: MainTab) {
        if (target == currentTab) return
        if (tabBackStack.lastOrNull() != currentTab) {
            tabBackStack.add(currentTab)
            if (tabBackStack.size > 12) {
                tabBackStack.removeAt(0)
            }
        }
        currentTab = target
    }

    val snackbarHostState = remember { SnackbarHostState() }
    LaunchedEffect(snackbarMsg) {
        val msg = snackbarMsg ?: return@LaunchedEffect
        snackbarHostState.showSnackbar(msg)
        vm.clearSnackbar()
    }

    // Launchers
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        pendingCameraUri = null
        if (success && uri != null) {
            vm.analyzeLogbookPhoto(uri)
        }
    }

    fun launchCameraSavingToDcim() {
        runCatching {
            val uri = CameraPhotoStore.createDcimCameraPhotoUri(context)
            pendingCameraUri = uri
            cameraLauncher.launch(uri)
        }.onFailure { err ->
            vm.showMessage(err.localizedMessage ?: "Erro ao preparar câmera.")
        }
    }

    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        val camGranted = grants[Manifest.permission.CAMERA] == true
        if (camGranted) {
            launchCameraSavingToDcim()
        } else {
            vm.showMessage("Permissão de câmera necessária para fotografar o diário.")
        }
    }

    fun startCameraWithPermissionCheck() {
        val needed = buildList {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) {
                add(Manifest.permission.CAMERA)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.P &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            ) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
        if (needed.isEmpty()) {
            launchCameraSavingToDcim()
        } else {
            cameraPermissionLauncher.launch(needed.toTypedArray())
        }
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null) {
            vm.analyzeLogbookPhoto(uri)
        }
    }

    val xltPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.importCivXltUri(uri)
        }
    }

    val jsonRestoreLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            vm.restoreBackupFromUri(uri)
        }
    }

    val localFolderLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            runCatching {
                val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                context.contentResolver.takePersistableUriPermission(uri, flags)
            }
            val displayName = DocumentFile.fromTreeUri(context, uri)?.name ?: uri.lastPathSegment ?: "Pasta selecionada"
            vm.setLocalBackupFolder(uri, displayName)
        }
    }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) { /* optional: alerts only shown when granted */ }

    val driveConsentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult()
    ) { result ->
        vm.handleDriveConsentIntent(result.data)
    }

    fun requireCanacThen(action: () -> Unit) {
        if (!vm.isCanacConfigured()) {
            showCanacRequiredDialog = true
        } else {
            action()
        }
    }

    // Full-screen overlay routes: CIV Reconciliation, Review Screen, or Detail Screen
    val activeCivPlan = civReconciliationPlan
    if (activeCivPlan != null) {
        BackHandler {
            vm.dismissCivReconciliation()
        }
        CivReconciliationScreen(
            plan = activeCivPlan,
            onBack = { vm.dismissCivReconciliation() },
            onToggleDeletion = vm::toggleCivDeletion,
            onToggleMergeImport = vm::toggleCivMergeImport,
            onToggleMergeLinkMode = vm::toggleCivMergeLinkMode,
            onConfirm = {
                vm.confirmCivReconciliation {
                    navigateToTab(MainTab.LOG)
                }
            }
        )
        return
    }

    if (reviewState !is ReviewUiState.Idle) {
        BackHandler {
            vm.dismissReview()
        }
        FlightReviewScreen(
            state = reviewState,
            onBack = { vm.dismissReview() },
            onUpdateCandidate = vm::updateReviewCandidate,
            onUpdateVorCheck = vm::updateReviewVorCheck,
            onChangeCandidateAction = vm::changeReviewCandidateAction,
            onSaveSelected = {
                vm.saveConfirmedReviewFlights {
                    navigateToTab(MainTab.LOG)
                }
            }
        )
        return
    }

    val selectedFlight = remember(selectedFlightId, flights) {
        selectedFlightId?.let { id -> flights.firstOrNull { it.id == id } }
    }
    if (selectedFlight != null) {
        FlightDetailScreen(
            flight = selectedFlight,
            onBack = { selectedFlightId = null },
            onMarkCivRegistered = { vm.markAsCivRegistered(selectedFlight.id) },
            onUpdateFlight = { updated -> vm.updateExistingFlight(updated) },
            onDeleteFlight = {
                vm.deleteExistingFlight(selectedFlight.id) {
                    selectedFlightId = null
                }
            },
            onRecalculateLocally = vm::recalculateEditedFlightLocally,
            onFetchDeceaPair = vm::fetchDeceaPair
        )
        return
    }

    BackHandler(enabled = tabBackStack.isNotEmpty() || currentTab != MainTab.DASHBOARD) {
        if (tabBackStack.isNotEmpty()) {
            currentTab = tabBackStack.removeAt(tabBackStack.lastIndex)
        } else {
            currentTab = MainTab.DASHBOARD
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = when (currentTab) {
                            MainTab.DASHBOARD -> "Flight Logger"
                            MainTab.LOG -> "Diário & CIV"
                            MainTab.SETTINGS -> "Configurações"
                        },
                        fontWeight = FontWeight.Bold
                    )
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surfaceContainer
            ) {
                NavigationBarItem(
                    selected = currentTab == MainTab.DASHBOARD,
                    onClick = { navigateToTab(MainTab.DASHBOARD) },
                    icon = { Icon(Icons.Default.Dashboard, contentDescription = null) },
                    label = { Text(MainTab.DASHBOARD.label) }
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.LOG,
                    onClick = { navigateToTab(MainTab.LOG) },
                    icon = { Icon(Icons.Default.Flight, contentDescription = null) },
                    label = { Text(MainTab.LOG.label) }
                )
                NavigationBarItem(
                    selected = currentTab == MainTab.SETTINGS,
                    onClick = { navigateToTab(MainTab.SETTINGS) },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(MainTab.SETTINGS.label) }
                )
            }
        },
        floatingActionButton = {
            if (currentTab == MainTab.SETTINGS) {
                FloatingActionButton(
                    onClick = { settingsSaveAction?.invoke() },
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ) {
                    Icon(Icons.Default.Save, contentDescription = "Salvar configurações")
                }
            } else {
                FloatingActionButton(
                    onClick = {
                        requireCanacThen { showFabMenu = true }
                    },
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary
                ) {
                    Icon(Icons.Default.Add, contentDescription = "Registrar voo ou importar")
                }
            }
        }
    ) { innerPadding ->
        when (currentTab) {
            MainTab.DASHBOARD -> {
                val pendingCivCount = remember(flights) {
                    flights.count { it.isUserFlight() && !it.isCivRegistered }
                }
                DashboardScreen(
                    summary = dashboardSummary,
                    filter = dashboardFilter,
                    aircraftStatuses = aircraftStatuses,
                    pendingCivCount = pendingCivCount,
                    canacConfigured = vm.isCanacConfigured(),
                    onToggleRole = vm::toggleRoleFilter,
                    onToggleModel = vm::toggleModelFilter,
                    onSelectRegistration = vm::selectRegistrationFilter,
                    onTogglePeriod = vm::togglePeriodFilter,
                    onToggleIfr = vm::toggleIfrFilter,
                    onClearFilters = vm::clearDashboardFilters,
                    onSaveManualVorCheck = vm::saveManualVorCheck,
                    onToggleMuteAircraft = vm::toggleMuteAircraft,
                    onOpenSettingsForCanac = { navigateToTab(MainTab.SETTINGS) },
                    onOpenPendingCivLog = {
                        vm.setLogCivFilter(LogCivFilter.PENDING_CIV)
                        navigateToTab(MainTab.LOG)
                    },
                    modifier = Modifier.padding(innerPadding)
                )
            }
            MainTab.LOG -> {
                FlightLogScreen(
                    flights = flights,
                    searchQuery = logSearchQuery,
                    civFilter = logCivFilter,
                    onSearchQueryChange = vm::setLogSearchQuery,
                    onCivFilterChange = vm::setLogCivFilter,
                    onSelectFlight = { id -> selectedFlightId = id },
                    modifier = Modifier.padding(innerPadding)
                )
            }
            MainTab.SETTINGS -> {
                val civImportedCount = remember(flights) {
                    flights.count { it.source == FlightSource.CIV_IMPORT }
                }
                SettingsScreen(
                    settings = settings,
                    civImportedCount = civImportedCount,
                    driveBusy = driveBusy,
                    localBackupBusy = localBackupBusy,
                    driveBackups = driveBackups,
                    onSaveSettings = vm::saveSettings,
                    onRegisterSaveAction = { settingsSaveAction = it },
                    onThemeModeChange = vm::setThemeMode,
                    onDeleteCivImports = vm::deleteCivImports,
                    onImportCivXlt = {
                        requireCanacThen {
                            xltPickerLauncher.launch(arrayOf("*/*"))
                        }
                    },
                    onRequestNotificationPermissionIfNeeded = {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) != PackageManager.PERMISSION_GRANTED
                        ) {
                            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                    onPickLocalBackupFolder = {
                        localFolderLauncher.launch(null)
                    },
                    onRunLocalBackupNow = vm::runLocalBackupNow,
                    onRestoreLatestLocalBackup = vm::restoreLatestLocalBackup,
                    onImportOtherJsonBackup = {
                        jsonRestoreLauncher.launch(arrayOf("application/json", "*/*"))
                    },
                    onDriveBackupUpload = {
                        vm.startDriveBackupUpload { pendingIntent ->
                            driveConsentLauncher.launch(IntentSenderRequest.Builder(pendingIntent).build())
                        }
                    },
                    onDriveBackupRestoreList = {
                        vm.startDriveBackupList { pendingIntent ->
                            driveConsentLauncher.launch(IntentSenderRequest.Builder(pendingIntent).build())
                        }
                    },
                    onSelectDriveBackupToRestore = vm::restoreFromDriveBackup,
                    onDismissDriveBackups = vm::dismissDriveBackupsDialog,
                    modifier = Modifier.padding(innerPadding)
                )
            }
        }
    }

    if (showFabMenu) {
        val activeGeminiModel = settings.geminiModel.trim().ifEmpty { "Gemini" }
        val menuItemColors = ListItemDefaults.colors(containerColor = Color.Transparent)
        ModalBottomSheet(
            onDismissRequest = { showFabMenu = false },
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 24.dp)
            ) {
                Text(
                    text = "Adicionar / Importar Voos",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)
                )
                ListItem(
                    headlineContent = { Text("Tirar foto do diário de bordo") },
                    supportingContent = { Text("Salva em DCIM/Camera e lê com $activeGeminiModel") },
                    leadingContent = { Icon(Icons.Default.CameraAlt, contentDescription = null) },
                    colors = menuItemColors,
                    modifier = Modifier.clickable {
                        showFabMenu = false
                        startCameraWithPermissionCheck()
                    }
                )
                ListItem(
                    headlineContent = { Text("Escolher foto da galeria") },
                    supportingContent = { Text("Selecionar foto da galeria ou Google Fotos") },
                    leadingContent = { Icon(Icons.Default.PhotoLibrary, contentDescription = null) },
                    colors = menuItemColors,
                    modifier = Modifier.clickable {
                        showFabMenu = false
                        galleryLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    }
                )
                ListItem(
                    headlineContent = { Text("Lançar voo manualmente") },
                    supportingContent = { Text("Preencher formulário com cálculo automático DECEA") },
                    leadingContent = { Icon(Icons.Default.EditNote, contentDescription = null) },
                    colors = menuItemColors,
                    modifier = Modifier.clickable {
                        showFabMenu = false
                        vm.startManualEntry()
                    }
                )
                ListItem(
                    headlineContent = { Text("Importar CIV Digital (XLT)") },
                    supportingContent = { Text("Importa apenas lançamentos com status CADASTRADO") },
                    leadingContent = { Icon(Icons.Default.UploadFile, contentDescription = null) },
                    colors = menuItemColors,
                    modifier = Modifier.clickable {
                        showFabMenu = false
                        xltPickerLauncher.launch(arrayOf("*/*"))
                    }
                )
                Spacer(modifier = Modifier.height(8.dp))
            }
        }
    }

    if (showCanacRequiredDialog) {
        AlertDialog(
            onDismissRequest = { showCanacRequiredDialog = false },
            title = { Text("CANAC obrigatório") },
            text = {
                Text("Antes de fotografar o diário, lançar voos ou importar sua CIV, informe seu código CANAC nas Configurações.")
            },
            confirmButton = {
                Button(onClick = {
                    showCanacRequiredDialog = false
                    navigateToTab(MainTab.SETTINGS)
                }) {
                    Text("Ir para Configurações")
                }
            },
            dismissButton = {
                TextButton(onClick = { showCanacRequiredDialog = false }) {
                    Text("Fechar")
                }
            }
        )
    }
}
