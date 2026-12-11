package com.finalexam.to_do_list.notification

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build

object TaskReminderScheduler {
    internal enum class Mode { EXACT, INEXACT }

    private fun reminderIntent(context: Context, taskId: String, uid: String, remindAt: Long?) =
        Intent(context, TaskReminderReceiver::class.java).apply {
            data = Uri.Builder().scheme("todolist").authority("reminder")
                .appendPath(uid).appendPath(taskId).apply {
                    if (remindAt != null) appendPath(remindAt.toString())
                }.build()
            if (remindAt != null) {
                putExtra("task_id", taskId)
                putExtra("account_uid", uid)
                putExtra("scheduled_at", remindAt)
            }
        }

    internal fun cancelLegacy(context: Context, id: String) {
        val broadcast = Intent(context, TaskReminderReceiver::class.java).apply {
            data = Uri.parse("todolist://reminder/$id")
        }
        cancel(context, broadcast)
    }

    private fun manager(context: Context) = context.getSystemService(AlarmManager::class.java)
    fun canScheduleExactAlarms(context: Context) =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S || manager(context).canScheduleExactAlarms()

    internal fun preferredMode(context: Context) =
        if (canScheduleExactAlarms(context)) Mode.EXACT else Mode.INEXACT

    internal fun schedule(context: Context, taskId: String, uid: String, remindAt: Long, mode: Mode, currentTime: Long): Mode? {
        if (remindAt <= currentTime) return null
        val alarm = manager(context)
        val operation = PendingIntent.getBroadcast(
            context, 0, reminderIntent(context, taskId, uid, remindAt), PendingIntent.FLAG_IMMUTABLE
        )
        return try {
            if (mode == Mode.EXACT) {
                alarm.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, remindAt, operation)
            } else alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, remindAt, operation)
            mode
        } catch (_: SecurityException) {
            if (mode == Mode.INEXACT) null else runCatching {
                alarm.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, remindAt, operation)
                Mode.INEXACT
            }.getOrNull()
        }
    }

    internal fun cancel(context: Context, taskId: String, uid: String, remindAt: Long?) {
        cancel(context, reminderIntent(context, taskId, uid, remindAt))
    }

    private fun cancel(context: Context, intent: Intent) {
        val operation = PendingIntent.getBroadcast(
            context, 0, intent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        ) ?: return
        manager(context).cancel(operation)
        operation.cancel()
    }
}
