package com.flightlogger.app.data.media

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

object CameraPhotoStore {

    private val FILE_TIMESTAMP_FORMATTER: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    /**
     * Creates a destination Uri in the standard Android DCIM/Camera directory
     * so captured logbook photos are permanently stored in the user's Camera gallery.
     */
    fun createDcimCameraPhotoUri(context: Context): Uri {
        val timestamp = LocalDateTime.now().format(FILE_TIMESTAMP_FORMATTER)
        val fileName = "FLIGHT_LOG_$timestamp.jpg"

        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_DCIM}/Camera")
            }
            context.contentResolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("Não foi possível criar arquivo em DCIM/Camera.")
        } else {
            @Suppress("DEPRECATION")
            val cameraDir = File(
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DCIM),
                "Camera"
            )
            if (!cameraDir.exists()) cameraDir.mkdirs()
            val file = File(cameraDir, fileName)
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file
            )
        }
    }
}
