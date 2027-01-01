package com.velox.studio.core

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
import com.velox.studio.MainActivity
import com.velox.studio.R

/**
 * Lightweight local Android notifier for VELOX Together background events
 * (Room Invites & Room Chat messages while the user is in another app or screen-off).
 */
object TogetherNotifier {
    private const val CHANNEL_ID = "velox_together_social"
    private const val NOTIF_ID_INVITE = 4201
    private const val NOTIF_ID_CHAT = 4202

    private fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                val ch = NotificationChannel(
                    CHANNEL_ID,
                    "VELOX Together & Sohbet",
                    NotificationManager.IMPORTANCE_HIGH
                ).apply {
                    description = "Oda davetleri ve canlı sohbet mesajları"
                }
                nm.createNotificationChannel(ch)
            }
        }
    }

    private fun canNotify(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED
            ) return false
        }
        return NotificationManagerCompat.from(context).areNotificationsEnabled()
    }

    private fun launchIntent(context: Context): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        return PendingIntent.getActivity(
            context,
            4200,
            intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
    }

    fun notifyRoomInvite(context: Context, fromName: String, trackTitle: String, roomCode: String) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val body = if (trackTitle.isNotBlank()) {
            "$fromName seni '$trackTitle' dinlemeye davet ediyor (#$roomCode)"
        } else {
            "$fromName seni birlikte dinlemeye davet ediyor (#$roomCode)"
        }
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("VELOX Jam Daveti")
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchIntent(context))
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_INVITE, notif) }
    }

    fun notifyChatMessage(context: Context, senderName: String, text: String) {
        if (!canNotify(context)) return
        ensureChannel(context)
        val notif = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(senderName)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(launchIntent(context))
            .build()
        runCatching { NotificationManagerCompat.from(context).notify(NOTIF_ID_CHAT, notif) }
    }
}
