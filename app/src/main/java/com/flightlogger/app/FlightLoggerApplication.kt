package com.flightlogger.app

import android.app.Application
import com.flightlogger.app.data.alerts.AircraftAlertScheduler
import com.flightlogger.app.data.backup.BackupScheduler
import com.flightlogger.app.data.backup.LocalAutoBackupManager
import com.flightlogger.app.data.local.AndroidKeystoreSecretStore
import com.flightlogger.app.data.local.FlightDatabaseHelper
import com.flightlogger.app.data.local.FlightRepository
import com.flightlogger.app.data.local.SecretStore
import com.flightlogger.app.data.remote.DeceaApiClient
import com.flightlogger.app.data.remote.GeminiVisionClient
import com.flightlogger.app.data.remote.GoogleDriveBackupManager
import com.flightlogger.app.data.remote.LogbookPageProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class FlightLoggerApplication : Application() {

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val baseHttpClient = OkHttpClient()

    lateinit var databaseHelper: FlightDatabaseHelper
        private set
    lateinit var secretStore: SecretStore
        private set
    lateinit var repository: FlightRepository
        private set
    lateinit var deceaApiClient: DeceaApiClient
        private set
    lateinit var geminiVisionClient: GeminiVisionClient
        private set
    lateinit var logbookPageProcessor: LogbookPageProcessor
        private set
    lateinit var googleDriveBackupManager: GoogleDriveBackupManager
        private set
    lateinit var localAutoBackupManager: LocalAutoBackupManager
        private set

    override fun onCreate() {
        super.onCreate()
        databaseHelper = FlightDatabaseHelper(this)
        secretStore = AndroidKeystoreSecretStore(this)
        repository = FlightRepository(databaseHelper, secretStore)
        deceaApiClient = DeceaApiClient(
            repository = repository,
            httpClient = baseHttpClient.newBuilder()
                .connectTimeout(12, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .build()
        )
        geminiVisionClient = GeminiVisionClient(
            context = this,
            httpClient = baseHttpClient.newBuilder()
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(90, TimeUnit.SECONDS)
                .writeTimeout(60, TimeUnit.SECONDS)
                .build()
        )
        logbookPageProcessor = LogbookPageProcessor(deceaApiClient)
        googleDriveBackupManager = GoogleDriveBackupManager(
            context = this,
            httpClient = baseHttpClient.newBuilder()
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        )
        localAutoBackupManager = LocalAutoBackupManager(this)

        appScope.launch {
            repository.initialize()
            BackupScheduler.syncSchedule(this@FlightLoggerApplication, repository.settings.value)
            AircraftAlertScheduler.ensureScheduled(this@FlightLoggerApplication)
        }
    }
}
