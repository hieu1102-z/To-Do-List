package com.finalexam.to_do_list.notification

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import com.finalexam.to_do_list.R

internal object InvitationNotifications {
    private const val CHANNEL_ID = "category_invitations"
    private const val NOTIFICATION_ID = 1

    fun tag(uid: String) = "$CHANNEL_ID:$uid"

    fun show(context: Context, uid: String, count: Int): Boolean {
        if (count <= 0 || !NotificationPreferences.isEnabled(context)) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false

        val manager = context.getSystemService(NotificationManager::class.java) ?: return false
        if (!manager.areNotificationsEnabled()) return false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            var channel = manager.getNotificationChannel(CHANNEL_ID)
            if (channel == null) {
                manager.createNotificationChannel(NotificationChannel(
                    CHANNEL_ID,
                    context.getString(R.string.invitation_notification_channel),
                    NotificationManager.IMPORTANCE_HIGH
                ))
                channel = manager.getNotificationChannel(CHANNEL_ID)
            }
            if (channel == null || channel.importance == NotificationManager.IMPORTANCE_NONE) return false
        }

        val contentIntent = PendingIntent.getActivity(
            context, 0, InvitationNotificationIntent.openInbox(context, uid), PendingIntent.FLAG_IMMUTABLE
        )
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_checklist)
            .setContentTitle(context.getString(R.string.invitation_notification_title))
            .setContentText(context.getString(R.string.invitation_notification_message, count))
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        return try {
            manager.notify(tag(uid), NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    fun cancel(context: Context, uid: String) {
        context.getSystemService(NotificationManager::class.java)?.cancel(tag(uid), NOTIFICATION_ID)
    }
}
