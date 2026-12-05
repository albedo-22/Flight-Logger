package com.flightlogger.app.data.alerts

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.flightlogger.app.MainActivity
import com.flightlogger.app.R
import com.flightlogger.app.domain.model.AircraftAlertItem

object AircraftAlertNotificationHelper {

    private const val CHANNEL_ID = "flight_logger_aircraft_alerts"
    private const val VOR_NOTIFICATION_ID = 4201
    private const val MAINT_NOTIFICATION_ID = 4202

    fun notifyAlerts(context: Context, alerts: List<AircraftAlertItem>) {
        if (alerts.isEmpty()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Alertas de Aeronave (VOR e Manutenção)",
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = "Notifica quando o Check VOR ou as horas de manutenção estiverem próximos do vencimento."
        }
        manager.createNotificationChannel(channel)

        val openAppIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            context,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val vorAlerts = alerts.filter { it.isVor }
        if (vorAlerts.isNotEmpty()) {
            val body = vorAlerts.joinToString("\n") { it.message }
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_flight)
                .setContentTitle("Alerta de Check VOR")
                .setContentText(vorAlerts.first().message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(VOR_NOTIFICATION_ID, notif)
        }

        val maintAlerts = alerts.filter { !it.isVor }
        if (maintAlerts.isNotEmpty()) {
            val body = maintAlerts.joinToString("\n") { it.message }
            val notif = NotificationCompat.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_launcher_flight)
                .setContentTitle("Alerta de Manutenção")
                .setContentText(maintAlerts.first().message)
                .setStyle(NotificationCompat.BigTextStyle().bigText(body))
                .setPriority(NotificationCompat.PRIORITY_HIGH)
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .build()
            NotificationManagerCompat.from(context).notify(MAINT_NOTIFICATION_ID, notif)
        }
    }
}
