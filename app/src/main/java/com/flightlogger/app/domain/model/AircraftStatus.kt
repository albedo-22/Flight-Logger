package com.flightlogger.app.domain.model

data class VorCheckRecord(
    val id: Long = 0L,
    val aircraftRegistration: String,
    val aircraftRegistrationNormalized: String,
    val checkDate: String, // yyyy-MM-dd
    val expirationDate: String, // yyyy-MM-dd (+30 days RBAC 91.171)
    val isApprovedForIfr: Boolean,
    val details: String? = null,
    val createdAtMillis: Long = System.currentTimeMillis()
)

enum class AlertSeverity {
    OK,
    WARNING,
    CRITICAL
}

data class AircraftHealthStatus(
    val registration: String,
    val registrationNormalized: String,
    val model: String?,
    val isMuted: Boolean,
    val latestVorCheck: VorCheckRecord?,
    val vorDaysRemaining: Long?,
    val vorSeverity: AlertSeverity?,
    val maintenanceNextType: String?,
    val maintenanceRemainingHours: Double?,
    val maintenanceSeverity: AlertSeverity?,
    val airframeTotalHours: Double? = null,
    val averageFuelBurnLph: Double? = null,
    val fuelBlockCount: Int = 0,
    val fuelMeasuredLegsCount: Int = 0,
    val fuelWindowDays: Int = 30,
    val hasFuelRecords: Boolean = false
)

data class AircraftAlertItem(
    val registration: String,
    val isVor: Boolean,
    val severity: AlertSeverity,
    val message: String
)
