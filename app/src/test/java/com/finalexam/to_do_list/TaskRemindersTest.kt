package com.finalexam.to_do_list

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import com.finalexam.to_do_list.model.repository.AccountWorkspace
import com.finalexam.to_do_list.notification.AccountReminders
import com.finalexam.to_do_list.notification.NotificationHelper
import com.finalexam.to_do_list.notification.NotificationPreferences
import com.finalexam.to_do_list.notification.TaskReminderReceiver
import com.finalexam.to_do_list.notification.TaskReminderScheduler
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TaskRemindersTest : DatabaseTestBase() {
    private var now = 1_000_000L
    private val alarms get() = shadowOf(context.getSystemService(AlarmManager::class.java))
    private val notifications get() = shadowOf(context.getSystemService(NotificationManager::class.java))

    @After fun clearReminders() = AccountReminders.cancel(context, uid)

    @Test fun keepsPending() {
        val at = reminder()
        reconcile()
        val scheduled = alarms.scheduledAlarms.single()
        assertEquals(at, scheduled.triggerAtMs)
        assertEquals(0L, scheduled.windowLengthMs)
        assertTrue(scheduled.isAllowWhileIdle)

        now = at - 1_000L
        reconcile()
        assertSame(scheduled, alarms.scheduledAlarms.single())

        now = at + 1_000L
        reconcile()
        assertSame(scheduled, alarms.scheduledAlarms.single())
    }

    @Test fun keepsPosted() {
        val at = reminder()
        reconcile()
        assertNotNull(alarms.nextScheduledAlarm)
        now = at + 1_000L
        TaskReminderReceiver.deliver(context, AccountWorkspace(uid, database), "task", at) { true }
        val posted = notifications.getNotification(uid, "task".hashCode())
        assertNotNull(posted)

        reconcile()

        assertSame(posted, notifications.getNotification(uid, "task".hashCode()))
        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun changesTime() {
        val originalAt = reminder()
        reconcile()
        val newAt = originalAt + 60_000L
        execute("UPDATE task_reminders SET remind_at=? WHERE task_id='task'", newAt)

        reconcile()

        assertEquals(newAt, alarms.scheduledAlarms.single().triggerAtMs)
        now = originalAt + 1_000L
        TaskReminderReceiver.deliver(context, AccountWorkspace(uid, database), "task", originalAt) { true }
        assertNull(notifications.getNotification(uid, "task".hashCode()))
    }

    @Test fun dropsInvalid() {
        val ids = listOf("complete", "trash", "disabled", "removed")
        ids.forEach { reminder(id = it) }
        reconcile()
        assertEquals(ids.size, alarms.scheduledAlarms.size)
        ids.forEach { NotificationHelper.show(context, it, "Task", uid) }
        assertEquals(ids.size, notifications.size())
        execute("UPDATE tasks SET is_done=1, completed_at=10 WHERE id='complete'")
        execute("UPDATE tasks SET deleted_at=10 WHERE id='trash'")
        execute("UPDATE task_reminders SET is_enabled=0 WHERE task_id='disabled'")
        execute("DELETE FROM task_reminders WHERE task_id='removed'")

        reconcile()

        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertEquals(0, notifications.size())
    }

    @Test fun dropsWhenOff() {
        reminder()
        reconcile()
        assertEquals(1, alarms.scheduledAlarms.size)

        NotificationPreferences.setEnabled(context, false)
        reconcile()

        assertTrue(alarms.scheduledAlarms.isEmpty())
    }

    @Test fun skipsOld() {
        reminder(at = now - 1L)

        reconcile(rebuild = true)

        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(notifications.getNotification(uid, "task".hashCode()))
    }

    @Test fun postsSaveAtBoundary() {
        val at = reminder()
        now = at + 1_000L

        reconcile(justSaved = "task" to at)

        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNotNull(notifications.getNotification(uid, "task".hashCode()))
        context.getSystemService(NotificationManager::class.java).cancel(uid, "task".hashCode())
        reconcile()
        assertNull(notifications.getNotification(uid, "task".hashCode()))
    }

    @Test fun rebuildsFuture() {
        val at = reminder()
        reconcile()
        assertNotNull(alarms.nextScheduledAlarm)

        reconcile(rebuild = true)

        assertEquals(at, alarms.scheduledAlarms.single().triggerAtMs)
    }

    @Test fun locksSharedReminders() {
        val at = reminder()
        execute("UPDATE users SET email_verified=1 WHERE uid=?", uid)
        user("shared-viewer")
        member("shared-viewer", role = "VIEWER")
        reconcile()
        val store = AccountWorkspace(uid, database)
        TaskReminderReceiver.deliver(context, store, "task", at) { true }
        assertNotNull(notifications.getNotification(uid, "task".hashCode()))

        execute("UPDATE users SET email_verified=0 WHERE uid=?", uid)
        store.rememberUnverifiedCategoryLocks()
        reconcile()
        TaskReminderReceiver.deliver(context, store, "task", at) { true }
        assertTrue(alarms.scheduledAlarms.isEmpty())
        assertNull(notifications.getNotification(uid, "task".hashCode()))
        assertEquals(1, count("task_reminders"))

        execute("UPDATE users SET email_verified=1 WHERE uid=?", uid)
        store.clearCategoryLock(category)
        reconcile()
        assertEquals(at, alarms.scheduledAlarms.single().triggerAtMs)
    }

    @Test fun replacesLegacy() {
        val at = reminder()
        val legacyIntent = Intent(context, TaskReminderReceiver::class.java).apply {
            data = Uri.parse("todolist://reminder/$uid/task")
            putExtra("task_id", "task")
            putExtra("account_uid", uid)
            putExtra("scheduled_at", at)
        }
        val legacyOperation = PendingIntent.getBroadcast(
            context, 0, legacyIntent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        context.getSystemService(AlarmManager::class.java).setExactAndAllowWhileIdle(
            AlarmManager.RTC_WAKEUP, at, legacyOperation,
        )
        context.getSharedPreferences("account_reminders", Context.MODE_PRIVATE).edit()
            .putStringSet(uid, setOf("task")).apply()

        reconcile()

        assertEquals(at, alarms.scheduledAlarms.single().triggerAtMs)
        assertNull(PendingIntent.getBroadcast(
            context, 0, legacyIntent, PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE,
        ))
    }

    @Test fun schedulesInexact() {
        val at = now + 30_000L
        val result = TaskReminderScheduler.schedule(
            context, "task", uid, at, TaskReminderScheduler.Mode.INEXACT, now,
        )

        assertEquals(TaskReminderScheduler.Mode.INEXACT, result)
        val scheduled = alarms.scheduledAlarms.single()
        assertEquals(at, scheduled.triggerAtMs)
        assertTrue(scheduled.windowLengthMs != 0L)
        assertTrue(scheduled.isAllowWhileIdle)
    }

    private fun reminder(id: String = "task", at: Long = now + 30_000L): Long {
        task(id)
        execute(
            "INSERT INTO task_reminders(task_id,user_uid,remind_at,client_updated_at) VALUES(?,?,?,10)",
            id, uid, at,
        )
        return at
    }

    private fun reconcile(justSaved: Pair<String, Long>? = null, rebuild: Boolean = false) {
        AccountReminders.reconcileCurrentAccount(context, AccountWorkspace(uid, database), justSaved, rebuild, currentTime = { now })
    }
}
