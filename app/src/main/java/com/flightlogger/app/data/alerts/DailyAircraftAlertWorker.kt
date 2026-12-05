package com.flightlogger.app.data.alerts

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.flightlogger.app.FlightLoggerApplication
import com.flightlogger.app.domain.logic.AircraftHealthEvaluator
import java.time.LocalDate

class DailyAircraftAlertWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as FlightLoggerApplication
        val repository = app.repository
        repository.initialize()

        val settings = repository.settings.value
        val today = LocalDate.now()
        val todayIso = today.toString()

        if (settings.lastAircraftAlertDateIso == todayIso) {
            return Result.success()
        }

        val statuses = AircraftHealthEvaluator.evaluate(
            flights = repository.flights.value,
            vorChecks = repository.vorChecks.value,
            settings = settings,
            today = today
        )
        val alerts = AircraftHealthEvaluator.buildAlertItems(statuses)
        if (alerts.isNotEmpty()) {
            AircraftAlertNotificationHelper.notifyAlerts(applicationContext, alerts)
            repository.updateLastAircraftAlertDate(todayIso)
        }
        return Result.success()
    }
}
