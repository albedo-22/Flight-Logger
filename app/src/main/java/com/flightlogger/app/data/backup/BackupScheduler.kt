package com.flightlogger.app.data.backup

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.flightlogger.app.domain.model.AppSettings
import com.flightlogger.app.domain.model.BackupFrequency
import com.flightlogger.app.domain.model.BackupNetworkPolicy
import java.util.concurrent.TimeUnit

object BackupScheduler {

    const val UNIQUE_WORK_NAME = "flight_logger_periodic_backup"

    fun syncSchedule(context: Context, settings: AppSettings) {
        val workManager = WorkManager.getInstance(context)
        val anyTargetEnabled = settings.autoBackupLocalEnabled || settings.autoBackupDriveEnabled

        if (settings.backupFrequency == BackupFrequency.DISABLED || !anyTargetEnabled) {
            workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
            return
        }

        val intervalDays = when (settings.backupFrequency) {
            BackupFrequency.DISABLED -> return
            BackupFrequency.DAILY -> 1L
            BackupFrequency.WEEKLY -> 7L
            BackupFrequency.MONTHLY -> 30L
        }

        val networkType = if (!settings.autoBackupDriveEnabled) {
            NetworkType.NOT_REQUIRED
        } else {
            when (settings.backupNetworkPolicy) {
                BackupNetworkPolicy.WIFI_ONLY -> NetworkType.UNMETERED
                BackupNetworkPolicy.WIFI_AND_MOBILE -> NetworkType.CONNECTED
            }
        }

        val constraints = Constraints.Builder()
            .setRequiredNetworkType(networkType)
            .build()

        val request = PeriodicWorkRequestBuilder<PeriodicBackupWorker>(intervalDays, TimeUnit.DAYS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.MINUTES)
            .build()

        workManager.enqueueUniquePeriodicWork(
            UNIQUE_WORK_NAME,
            ExistingPeriodicWorkPolicy.UPDATE,
            request
        )
    }
}
