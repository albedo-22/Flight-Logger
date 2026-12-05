package com.flightlogger.app.data.backup

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.flightlogger.app.FlightLoggerApplication
import com.flightlogger.app.data.remote.DriveAuthState
import com.flightlogger.app.domain.model.BackupFrequency
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter

class PeriodicBackupWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as FlightLoggerApplication
        val repository = app.repository
        repository.initialize()

        val settings = repository.settings.value
        val flights = repository.flights.value
        if (settings.backupFrequency == BackupFrequency.DISABLED) {
            return Result.success()
        }

        val currentHash = BackupIntegrity.computeContentHash(flights, settings)
        val nowFormatted = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd/MM/yyyy HH:mm"))
        val needLocal = settings.autoBackupLocalEnabled && currentHash != settings.lastLocalBackupHash
        val needDrive = settings.autoBackupDriveEnabled && currentHash != settings.lastDriveBackupHash

        if (!needLocal && !needDrive) {
            return Result.success()
        }

        val jsonContent = repository.exportBackupJson()
        var shouldRetry = false
        var permanentFailureMessage: String? = null
        var transientFailureMessage: String? = null

        if (needLocal) {
            try {
                app.localAutoBackupManager.writeBackupAtomically(jsonContent, settings.localBackupFolderUri)
                repository.updateBackupMetadata(
                    localAt = nowFormatted,
                    localHash = currentHash,
                    localStatus = "Sucesso"
                )
            } catch (e: Exception) {
                val msg = e.localizedMessage ?: "Falha ao gravar backup local."
                repository.updateBackupMetadata(
                    localAt = nowFormatted,
                    localStatus = "Erro: ${msg.take(120)}"
                )
                transientFailureMessage = "Backup local: $msg"
                shouldRetry = true
            }
        }

        if (needDrive) {
            when (val auth = app.googleDriveBackupManager.requestDriveAuthorization()) {
                is DriveAuthState.Authorized -> {
                    try {
                        app.googleDriveBackupManager.uploadBackupAtomically(auth.accessToken, jsonContent)
                        repository.updateBackupMetadata(
                            driveAt = nowFormatted,
                            driveHash = currentHash,
                            driveStatus = "Sucesso"
                        )
                    } catch (e: Exception) {
                        val msg = e.localizedMessage ?: "Falha na conexão com o Google Drive."
                        repository.updateBackupMetadata(
                            driveAt = nowFormatted,
                            driveStatus = "Erro: ${msg.take(120)}"
                        )
                        transientFailureMessage = "Google Drive: $msg"
                        shouldRetry = true
                    }
                }
                is DriveAuthState.NeedsConsent -> {
                    val msg = "Abra Configurações e toque em Enviar Drive Agora para reautorizar sua conta Google."
                    repository.updateBackupMetadata(
                        driveAt = nowFormatted,
                        driveStatus = "Reautorização Google necessária"
                    )
                    permanentFailureMessage = msg
                }
                is DriveAuthState.Error -> {
                    repository.updateBackupMetadata(
                        driveAt = nowFormatted,
                        driveStatus = "Erro: ${auth.message.take(120)}"
                    )
                    transientFailureMessage = auth.message
                    shouldRetry = true
                }
            }
        }

        if (permanentFailureMessage != null) {
            BackupNotificationHelper.notifyBackupFailure(
                applicationContext,
                "Backup automático precisa de atenção",
                permanentFailureMessage
            )
            return Result.failure()
        }

        if (shouldRetry) {
            if (runAttemptCount < 3) {
                return Result.retry()
            }
            BackupNotificationHelper.notifyBackupFailure(
                applicationContext,
                "Falha no backup automático",
                transientFailureMessage ?: "Não foi possível concluir o backup após novas tentativas."
            )
            return Result.failure()
        }

        return Result.success()
    }
}
