package com.finalexam.to_do_list.notification

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.database.SQLException
import android.os.Build
import android.util.Log
import com.finalexam.to_do_list.model.repository.AccountSession
import java.util.concurrent.Executors

class ReminderScheduleRecoveryReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val permissionGrant = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            intent.action == AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
        if (!permissionGrant && intent.action != Intent.ACTION_BOOT_COMPLETED) return

        val pending = goAsync()
        io.execute {
            try {
                if (permissionGrant && !TaskReminderScheduler.canScheduleExactAlarms(context)) return@execute
                val session = AccountSession.restore(context) ?: return@execute
                AccountSession.access(context, session) {
                    AccountReminders.reconcile(context, this, rebuild = true)
                }
            } catch (error: SQLException) {
                Log.w(TAG, "Could not rebuild reminder schedules", error)
            } catch (error: IllegalStateException) {
                Log.w(TAG, "Could not restore reminders for the current account", error)
            } finally {
                pending.finish()
            }
        }
    }

    companion object {
        private const val TAG = "ReminderRecovery"
        private val io = Executors.newSingleThreadExecutor()
    }
}
