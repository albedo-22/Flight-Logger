package com.flightlogger.app.data.backup

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.nio.file.Files
import java.nio.file.StandardCopyOption

data class LocalBackupResult(
    val fileName: String,
    val locationLabel: String,
    val md5: String,
    val sizeBytes: Long
)

class LocalAutoBackupManager(private val context: Context) {

    suspend fun writeBackupAtomically(
        jsonContent: String,
        treeUriString: String?
    ): LocalBackupResult = withContext(Dispatchers.IO) {
        BackupIntegrity.validateBackupJson(jsonContent)

        if (!treeUriString.isNullOrBlank()) {
            val safDir = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString))
            if (safDir != null && safDir.exists() && safDir.canWrite()) {
                return@withContext writeToSafDirectoryAtomically(safDir, jsonContent)
            }
            throw IOException("Pasta de backup local sem permissão de escrita. Selecione a pasta novamente nas Configurações.")
        }

        val internalDir = File(context.filesDir, INTERNAL_BACKUP_DIR).apply { mkdirs() }
        writeToDirectoryAtomically(internalDir, jsonContent)
    }

    suspend fun readLatestLocalBackup(treeUriString: String?): String? = withContext(Dispatchers.IO) {
        if (!treeUriString.isNullOrBlank()) {
            val safDir = DocumentFile.fromTreeUri(context, Uri.parse(treeUriString))
            if (safDir != null && safDir.exists() && safDir.canRead()) {
                readFromSafDirectory(safDir)?.let { return@withContext it }
            }
        }
        val internalDir = File(context.filesDir, INTERNAL_BACKUP_DIR)
        readFromDirectory(internalDir)
    }

    internal fun writeToDirectoryAtomically(dir: File, jsonContent: String): LocalBackupResult {
        BackupIntegrity.validateBackupJson(jsonContent)
        if (!dir.exists()) dir.mkdirs()

        val bytes = jsonContent.toByteArray(StandardCharsets.UTF_8)
        val expectedMd5 = BackupIntegrity.computeBytesMd5(bytes)

        val staging = File(dir, STAGING_FILE_NAME)
        if (staging.exists()) staging.delete()

        FileOutputStream(staging).use { fos ->
            fos.write(bytes)
            fos.flush()
            fos.fd.sync()
        }

        val readBack = staging.readBytes()
        if (readBack.size != bytes.size || BackupIntegrity.computeBytesMd5(readBack) != expectedMd5) {
            staging.delete()
            throw IOException("Falha na verificação de integridade (MD5) do backup local.")
        }
        BackupIntegrity.validateBackupJson(String(readBack, StandardCharsets.UTF_8))

        val finalFile = File(dir, FINAL_FILE_NAME)
        try {
            Files.move(
                staging.toPath(),
                finalFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: Exception) {
            Files.move(
                staging.toPath(),
                finalFile.toPath(),
                StandardCopyOption.REPLACE_EXISTING
            )
        }

        // Guarantee single backup file policy
        dir.listFiles()?.forEach { file ->
            if (file.isFile &&
                file.name.startsWith(BACKUP_FILE_PREFIX) &&
                file.name.endsWith(".json") &&
                file.name != FINAL_FILE_NAME
            ) {
                file.delete()
            }
        }

        return LocalBackupResult(
            fileName = FINAL_FILE_NAME,
            locationLabel = dir.absolutePath,
            md5 = expectedMd5,
            sizeBytes = bytes.size.toLong()
        )
    }

    internal fun readFromDirectory(dir: File): String? {
        if (!dir.exists()) return null
        val candidates = listOf(File(dir, FINAL_FILE_NAME), File(dir, STAGING_FILE_NAME))
        for (file in candidates) {
            if (file.exists() && file.isFile) {
                val text = runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull() ?: continue
                if (runCatching { BackupIntegrity.validateBackupJson(text) }.isSuccess) {
                    return text
                }
            }
        }
        return null
    }

    private fun writeToSafDirectoryAtomically(dir: DocumentFile, jsonContent: String): LocalBackupResult {
        val bytes = jsonContent.toByteArray(StandardCharsets.UTF_8)
        val expectedMd5 = BackupIntegrity.computeBytesMd5(bytes)

        // Clean up any leftover staging file from an interrupted attempt
        dir.findFile(STAGING_FILE_NAME)?.delete()

        val staging = dir.createFile("application/json", STAGING_FILE_NAME)
            ?: throw IOException("Não foi possível criar arquivo temporário na pasta escolhida.")

        context.contentResolver.openOutputStream(staging.uri, "wt")?.use { out ->
            out.write(bytes)
            out.flush()
        } ?: run {
            staging.delete()
            throw IOException("Não foi possível abrir fluxo de escrita na pasta de backup.")
        }

        val readBack = context.contentResolver.openInputStream(staging.uri)?.use { it.readBytes() }
            ?: run {
                staging.delete()
                throw IOException("Não foi possível validar o arquivo de backup gravado.")
            }

        if (readBack.size != bytes.size || BackupIntegrity.computeBytesMd5(readBack) != expectedMd5) {
            staging.delete()
            throw IOException("Falha na verificação de integridade (MD5) após escrita do backup local.")
        }
        BackupIntegrity.validateBackupJson(String(readBack, StandardCharsets.UTF_8))

        // Delete previous backups only AFTER staging is verified valid
        dir.listFiles().forEach { child ->
            val name = child.name.orEmpty()
            if (child.uri != staging.uri &&
                name.startsWith(BACKUP_FILE_PREFIX) &&
                name.endsWith(".json")
            ) {
                child.delete()
            }
        }

        val renamed = staging.renameTo(FINAL_FILE_NAME)
        val finalName = if (renamed) FINAL_FILE_NAME else (staging.name ?: STAGING_FILE_NAME)

        return LocalBackupResult(
            fileName = finalName,
            locationLabel = dir.name ?: "Pasta configurada",
            md5 = expectedMd5,
            sizeBytes = bytes.size.toLong()
        )
    }

    private fun readFromSafDirectory(dir: DocumentFile): String? {
        val candidates = listOfNotNull(
            dir.findFile(FINAL_FILE_NAME),
            dir.findFile(STAGING_FILE_NAME)
        )
        for (doc in candidates) {
            val text = runCatching {
                context.contentResolver.openInputStream(doc.uri)?.use { it.bufferedReader().readText() }
            }.getOrNull() ?: continue
            if (runCatching { BackupIntegrity.validateBackupJson(text) }.isSuccess) {
                return text
            }
        }
        return null
    }

    companion object {
        const val INTERNAL_BACKUP_DIR = "backups"
        const val BACKUP_FILE_PREFIX = "flight_logger_backup_"
        const val FINAL_FILE_NAME = "flight_logger_backup_latest.json"
        const val STAGING_FILE_NAME = "flight_logger_backup_staging.json"
    }
}
