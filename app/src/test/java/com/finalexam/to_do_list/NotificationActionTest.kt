package com.finalexam.to_do_list

import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Intent
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.model.repository.AccountWorkspace
import com.finalexam.to_do_list.notification.NotificationHelper
import com.finalexam.to_do_list.notification.ReminderCompletionReceiver
import com.finalexam.to_do_list.notification.ReminderNotificationIntents
import com.finalexam.to_do_list.notification.TaskReminderReceiver
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
class NotificationActionTest : DatabaseTestBase() {
    @Test fun openTask() {
        val account = "account/one"
        val taskId = "task/with spaces?"
        NotificationHelper.show(context, taskId, "Task", account)
        val notification = posted(account, taskId)
        val pending = shadowOf(requireNotNull(notification.contentIntent))
        val intent = pending.savedIntent

        assertTrue(pending.isActivity)
        assertTrue(pending.isImmutable)
        assertEquals(HomeActivity::class.java.name, intent.component?.className)
        assertEquals(Intent.ACTION_VIEW, intent.action)
        assertEquals(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP, intent.flags)
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        assertEquals("reminder-task", intent.data?.authority)
        val target = requireNotNull(ReminderNotificationIntents.taskTarget(intent))
        assertEquals(account, target.uid)
        assertEquals(taskId, target.taskId)
        assertNull(ReminderNotificationIntents.completionTarget(intent))
    }

    @Test fun completeTask() {
        val taskId = "task/with spaces?"
        NotificationHelper.show(context, taskId, "Task", uid, canComplete = true)
        val action = posted(uid, taskId).actions.single()
        val pending = shadowOf(action.actionIntent)
        val intent = pending.savedIntent

        assertTrue(pending.isBroadcast)
        assertTrue(pending.isImmutable)
        assertEquals(ReminderCompletionReceiver::class.java.name, intent.component?.className)
        assertEquals("com.finalexam.to_do_list.action.COMPLETE_REMINDER", intent.action)
        assertEquals("reminder-complete", intent.data?.authority)
        val target = requireNotNull(ReminderNotificationIntents.completionTarget(intent))
        assertEquals(uid, target.uid)
        assertEquals(taskId, target.taskId)
        assertNull(ReminderNotificationIntents.taskTarget(intent))
    }

    @Test fun isolatesIntents() {
        val tasks = listOf(uid to "first-task", uid to "second-task", "other-account" to "first-task")
        tasks.forEach { (account, taskId) ->
            NotificationHelper.show(context, taskId, "Task", account, canComplete = true)
        }
        val opens = tasks.map { (account, taskId) -> posted(account, taskId).contentIntent }
        val completions = tasks.map { (account, taskId) -> posted(account, taskId).actions.single().actionIntent }

        assertEquals(6, (opens + completions).toSet().size)
        tasks.forEachIndexed { index, (account, taskId) ->
            val open = requireNotNull(ReminderNotificationIntents.taskTarget(shadowOf(opens[index]).savedIntent))
            val complete = requireNotNull(ReminderNotificationIntents.completionTarget(shadowOf(completions[index]).savedIntent))
            assertEquals(account, open.uid)
            assertEquals(taskId, open.taskId)
            assertEquals(open, complete)
        }
    }

    @Test fun checksRoles() {
        val taskId = "task"
        val scheduledAt = 1_000L
        val editor = "test-editor"
        val viewer = "test-viewer"
        task(taskId)
        user(editor)
        user(viewer)
        execute("UPDATE users SET email_verified=1")
        member(editor, role = "EDITOR")
        member(viewer, role = "VIEWER")
        for (account in listOf(uid, editor, viewer)) {
            execute(
                "INSERT INTO task_reminders(task_id,user_uid,remind_at,client_updated_at) VALUES(?,?,?,10)",
                taskId, account, scheduledAt,
            )
            TaskReminderReceiver.deliver(context, AccountWorkspace(account, database), taskId, scheduledAt) { true }
        }

        assertEquals(1, posted(uid, taskId).actions.size)
        assertEquals(1, posted(editor, taskId).actions.size)
        val viewerNotification = posted(viewer, taskId)
        assertTrue(viewerNotification.actions.isNullOrEmpty())
        assertEquals(viewer, ReminderNotificationIntents.taskTarget(shadowOf(viewerNotification.contentIntent).savedIntent)?.uid)
    }

    private fun posted(account: String, taskId: String): Notification = requireNotNull(
        shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(account, taskId.hashCode()),
    )
}
