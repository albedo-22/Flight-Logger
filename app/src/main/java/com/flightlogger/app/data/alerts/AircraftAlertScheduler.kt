package com.flightlogger.app.data.alerts

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

object AircraftAlertScheduler {

    const val UNIQUE_WORK_NAME = "flight_logger_daily_aircraft_alerts"

    fun ensureScheduled(context: Context) {
        val request = PeriodicWorkRequestBuilder<DailyAircraftAlertWorker>(1L, TimeUnit.DAYS)
            .build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            request
        )
    }
}
