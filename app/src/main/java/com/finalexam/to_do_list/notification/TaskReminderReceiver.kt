package com.finalexam.to_do_list.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.AccountWorkspace
import com.finalexam.to_do_list.model.repository.rows
import com.finalexam.to_do_list.model.repository.string
import java.util.concurrent.Executors

class TaskReminderReceiver : BroadcastReceiver() {
    companion object {
        private val io = Executors.newSingleThreadExecutor()

        internal fun deliver(
            context: Context, store: AccountWorkspace, taskId: String, scheduledAt: Long, isCurrentAccount: () -> Boolean
        ) {
            if (!NotificationPreferences.isEnabled(context)) return
            val row = store.sql.rows("""
                SELECT t.title,t.category_id,m.role FROM task_reminders r JOIN tasks t ON t.id=r.task_id
                JOIN categories c ON c.id=t.category_id
                JOIN category_members m ON m.category_id=c.id AND m.user_uid=r.user_uid
                WHERE r.task_id=? AND r.user_uid=? AND r.remind_at=? AND r.is_enabled=1 AND r.deleted_at IS NULL
                  AND t.deleted_at IS NULL AND c.deleted_at IS NULL AND t.is_done=0 AND m.status='ACTIVE'
            """.trimIndent(), taskId, store.uid, scheduledAt).firstOrNull() ?: return
            if (store.isCategoryLocked(row.string("category_id"))) return
            val title = row["title"] as? String ?: return
            val role = row["role"]
            if (isCurrentAccount()) {
                NotificationHelper.show(context, taskId, title, store.uid, canComplete = role == "OWNER" || role == "EDITOR")
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val taskId = intent.getStringExtra("task_id") ?: return
        val uid = intent.getStringExtra("account_uid") ?: return
        val scheduledAt = intent.getLongExtra("scheduled_at", 0)
        val pending = goAsync()
        io.execute {
            try {
                val session = AccountSession.restore(context)?.takeIf { it.uid == uid } ?: return@execute
                AccountSession.access(context, session) {
                    deliver(context, this, taskId, scheduledAt) { AccountSession.current(context) === session }
                }
            } catch (error: android.database.SQLException) {
                android.util.Log.w("ReminderReceiver", "Account reminder could not be checked", error)
            } catch (error: IllegalStateException) {
                android.util.Log.d("ReminderReceiver", "Account session changed", error)
            } finally { pending.finish() }
        }
    }
}
