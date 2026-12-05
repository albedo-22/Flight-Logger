package com.flightlogger.app.domain.model

import com.flightlogger.app.BuildConfig

enum class BackupFrequency {
    DISABLED,
    DAILY,
    WEEKLY,
    MONTHLY
}

enum class BackupNetworkPolicy {
    WIFI_ONLY,
    WIFI_AND_MOBILE
}

enum class ThemeMode {
    SYSTEM,
    LIGHT,
    DARK
}

data class AppSettings(
    val canac: String = "",
    val calculationBase: CalculationBase = CalculationBase.ENGINE_START_TO_CUTOFF,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val geminiApiKey: String = "",
    val geminiModel: String = BuildConfig.DEFAULT_GEMINI_MODEL,
    val deceaApiKey: String = "",
    val deceaApiPass: String = "",
    val googleAccountEmail: String? = null,
    val backupFrequency: BackupFrequency = BackupFrequency.DISABLED,
    val backupNetworkPolicy: BackupNetworkPolicy = BackupNetworkPolicy.WIFI_ONLY,
    val autoBackupLocalEnabled: Boolean = true,
    val autoBackupDriveEnabled: Boolean = true,
    val localBackupFolderUri: String? = null,
    val localBackupFolderDisplayName: String? = null,
    val lastLocalBackupAt: String? = null,
    val lastLocalBackupHash: String? = null,
    val lastLocalBackupStatus: String? = null,
    val lastDriveBackupAt: String? = null,
    val lastDriveBackupHash: String? = null,
    val lastDriveBackupStatus: String? = null,
    val vorAlertDaysBefore: Int = 5,
    val maintenanceAlertHoursThreshold: Double = 10.0,
    val fuelAvgWindowDays: Int = 30,
    val mutedAircraftRegistrations: Set<String> = emptySet(),
    val lastAircraftAlertDateIso: String? = null
)

data class RegistrationOption(
    val normalized: String,
    val display: String
)

data class DashboardFilter(
    val selectedRoles: Set<String> = emptySet(),
    val selectedModels: Set<String> = emptySet(),
    val selectedRegistrationNormalized: String? = null,
    val periodFilter: Set<PeriodFilterType> = emptySet(),
    val ifrFilter: Set<IfrFilterType> = emptySet()
) {
    fun canTogglePeriod(): Boolean = ifrFilter.isEmpty()
    fun canToggleIfr(): Boolean = periodFilter.isEmpty()
}

data class DashboardBreakdownItem(
    val label: String,
    val minutes: Int,
    val flightsCount: Int
)

data class DashboardSummary(
    val totalMinutes: Int,
    val totalSimulatorMinutes: Int = 0,
    val flightCount: Int,
    val totalLandings: Int,
    val totalNavigationMiles: Double,
    val byModel: List<DashboardBreakdownItem>,
    val byRole: List<DashboardBreakdownItem>,
    val availableRoles: List<String>,
    val availableModels: List<String>,
    val availableRegistrations: List<RegistrationOption> = emptyList()
)
