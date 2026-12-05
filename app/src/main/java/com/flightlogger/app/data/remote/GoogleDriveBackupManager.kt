package com.flightlogger.app.data.remote

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import com.flightlogger.app.data.backup.BackupIntegrity
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.Scope
import com.google.gson.Gson
import com.google.gson.JsonParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.concurrent.TimeUnit

data class DriveBackupFile(
    val id: String,
    val name: String,
    val modifiedTime: String,
    val md5Checksum: String? = null,
    val size: Long? = null
)

sealed class DriveAuthState {
    data class Authorized(val accessToken: String, val email: String?) : DriveAuthState()
    data class NeedsConsent(val pendingIntent: PendingIntent) : DriveAuthState()
    data class Error(val message: String) : DriveAuthState()
}

class GoogleDriveBackupManager(
    private val context: Context,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val gson = Gson()
    private val driveScope = Scope("https://www.googleapis.com/auth/drive.file")

    suspend fun requestDriveAuthorization(): DriveAuthState = withContext(Dispatchers.IO) {
        try {
            val request = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(driveScope))
                .build()
            val result = Identity.getAuthorizationClient(context)
                .authorize(request)
                .await()

            if (result.hasResolution()) {
                val pendingIntent = result.pendingIntent
                    ?: return@withContext DriveAuthState.Error("Consentimento Google necessário, mas PendingIntent nulo.")
                DriveAuthState.NeedsConsent(pendingIntent)
            } else {
                val token = result.accessToken
                    ?: return@withContext DriveAuthState.Error("Não foi possível obter access token do Google.")
                DriveAuthState.Authorized(token, result.toGoogleSignInAccount()?.email)
            }
        } catch (e: ApiException) {
            DriveAuthState.Error(
                "Erro Google OAuth (${e.statusCode}): verifique a configuração no Google Cloud Console (veja GOOGLE_DRIVE_SETUP.md)."
            )
        } catch (e: Exception) {
            DriveAuthState.Error("Falha na autenticação Google: ${e.localizedMessage ?: e.javaClass.simpleName}")
        }
    }

    fun handleConsentResult(data: Intent?): DriveAuthState {
        return try {
            val result = Identity.getAuthorizationClient(context)
                .getAuthorizationResultFromIntent(data)
            val token = result.accessToken
                ?: return DriveAuthState.Error("Access token não retornado após consentimento.")
            DriveAuthState.Authorized(token, result.toGoogleSignInAccount()?.email)
        } catch (e: ApiException) {
            DriveAuthState.Error("Erro Google OAuth (${e.statusCode}): ${e.localizedMessage ?: "verifique GOOGLE_DRIVE_SETUP.md"}")
        } catch (e: Exception) {
            DriveAuthState.Error("Erro ao processar autorização Google: ${e.localizedMessage}")
        }
    }

    suspend fun uploadBackupAtomically(accessToken: String, jsonContent: String): DriveBackupFile =
        withContext(Dispatchers.IO) {
            BackupIntegrity.validateBackupJson(jsonContent)
            val bytes = jsonContent.toByteArray(StandardCharsets.UTF_8)
            val expectedMd5 = BackupIntegrity.computeBytesMd5(bytes)
            val expectedSize = bytes.size.toLong()

            // 1. Capture existing backups before uploading staging
            val previousIds = listAllBackupFilesInternal(accessToken).map { it.id }

            // 2. Upload as staging file so connection drops never touch existing backup
            val stamp = LocalDateTime.now().format(STAGING_TIMESTAMP_FORMATTER)
            val stagingName = "$STAGING_PREFIX$stamp.json"
            val metadataJson = gson.toJson(
                mapOf(
                    "name" to stagingName,
                    "mimeType" to "application/json"
                )
            )

            val multipartBody = MultipartBody.Builder()
                .setType(MultipartBody.FORM)
                .addPart(
                    MultipartBody.Part.createFormData(
                        "metadata",
                        null,
                        metadataJson.toRequestBody("application/json; charset=utf-8".toMediaType())
                    )
                )
                .addPart(
                    MultipartBody.Part.createFormData(
                        "file",
                        stagingName,
                        bytes.toRequestBody("application/json; charset=utf-8".toMediaType())
                    )
                )
                .build()

            val uploadReq = Request.Builder()
                .url("https://www.googleapis.com/upload/drive/v3/files?uploadType=multipart&fields=id,name,md5Checksum,size,modifiedTime")
                .header("Authorization", "Bearer $accessToken")
                .post(multipartBody)
                .build()

            val uploaded = httpClient.newCall(uploadReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("Falha no upload para o Google Drive (${resp.code}): ${raw.take(250)}")
                }
                parseDriveFile(JsonParser.parseString(raw).asJsonObject)
            }

            // 3. Verify integrity (size and MD5 checksum returned by Google Drive)
            val sizeMismatch = uploaded.size != null && uploaded.size != expectedSize
            val md5Mismatch = uploaded.md5Checksum != null &&
                !uploaded.md5Checksum.equals(expectedMd5, ignoreCase = true)

            if (sizeMismatch || md5Mismatch) {
                runCatching { deleteFileBestEffort(accessToken, uploaded.id) }
                throw IOException("Integridade MD5/tamanho falhou no upload para o Google Drive. Backup anterior mantido.")
            }

            // 4. Promote staging file to canonical single backup name
            val patchJson = gson.toJson(mapOf("name" to FINAL_FILE_NAME))
            val patchReq = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files/${uploaded.id}?fields=id,name,md5Checksum,size,modifiedTime")
                .header("Authorization", "Bearer $accessToken")
                .patch(patchJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                .build()

            val promoted = httpClient.newCall(patchReq).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    runCatching { deleteFileBestEffort(accessToken, uploaded.id) }
                    throw IOException("Falha ao promover backup no Google Drive (${resp.code}): ${raw.take(250)}")
                }
                parseDriveFile(JsonParser.parseString(raw).asJsonObject)
            }

            // 5. Delete older backup/staging files only AFTER promotion succeeds
            previousIds.filter { it != promoted.id }.forEach { oldId ->
                runCatching { deleteFileBestEffort(accessToken, oldId) }
            }

            promoted
        }

    suspend fun listBackups(accessToken: String): List<DriveBackupFile> =
        withContext(Dispatchers.IO) {
            val all = listAllBackupFilesInternal(accessToken)
            val nonStaging = all.filterNot { it.name.startsWith(STAGING_PREFIX) }
            val ordered = if (nonStaging.isNotEmpty()) nonStaging else all
            ordered.sortedByDescending { it.name == FINAL_FILE_NAME }
        }

    private fun listAllBackupFilesInternal(accessToken: String): List<DriveBackupFile> {
        val url = "https://www.googleapis.com/drive/v3/files" +
            "?q=name%20contains%20%27flight_logger_backup_%27%20and%20trashed%3Dfalse" +
            "&orderBy=modifiedTime%20desc&fields=files(id,name,md5Checksum,size,modifiedTime)"
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $accessToken")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IOException("Erro ao listar backups no Drive (${resp.code}): ${raw.take(250)}")
            }
            val arr = JsonParser.parseString(raw).asJsonObject.getAsJsonArray("files")
            return arr?.map { parseDriveFile(it.asJsonObject) }.orEmpty()
        }
    }

    private fun deleteFileBestEffort(accessToken: String, fileId: String) {
        val req = Request.Builder()
            .url("https://www.googleapis.com/drive/v3/files/$fileId")
            .header("Authorization", "Bearer $accessToken")
            .delete()
            .build()
        httpClient.newCall(req).execute().use { /* ignore */ }
    }

    private fun parseDriveFile(obj: com.google.gson.JsonObject): DriveBackupFile {
        return DriveBackupFile(
            id = obj.get("id").asString,
            name = obj.get("name").asString,
            modifiedTime = obj.get("modifiedTime")?.asString.orEmpty(),
            md5Checksum = obj.get("md5Checksum")?.takeIf { !it.isJsonNull }?.asString,
            size = obj.get("size")?.takeIf { !it.isJsonNull }?.asString?.toLongOrNull()
        )
    }

    suspend fun downloadBackup(accessToken: String, fileId: String): String =
        withContext(Dispatchers.IO) {
            val req = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/files/$fileId?alt=media")
                .header("Authorization", "Bearer $accessToken")
                .get()
                .build()

            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (!resp.isSuccessful) {
                    throw IOException("Erro ao baixar backup do Drive (${resp.code}): ${raw.take(250)}")
                }
                raw
            }
        }

    companion object {
        const val FINAL_FILE_NAME = "flight_logger_backup_latest.json"
        const val STAGING_PREFIX = "flight_logger_backup_staging_"
        private val STAGING_TIMESTAMP_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss")
    }
}
