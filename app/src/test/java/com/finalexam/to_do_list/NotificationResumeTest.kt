package com.finalexam.to_do_list

import android.annotation.SuppressLint
import android.app.Application
import android.app.NotificationManager
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Paint
import android.os.Looper
import android.widget.TextView
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.notification.NotificationHelper
import com.finalexam.to_do_list.notification.ReminderCompletionReceiver
import com.finalexam.to_do_list.notification.ReminderNotificationIntents
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NotificationResumeTest {
    @Test fun completesCold() = NotificationJvmAccount().use { account ->
        val taskId = account.seedTask("Cold completion")
        val action = completeIntent(account, taskId, "Cold completion")
        account.coldStart()
        assertNull(AccountSession.current(account.context))

        sendCompletion(account, taskId, action)

        assertEquals(account.uid, AccountSession.current(account.context)?.uid)
        assertNull(shadowOf(account.context).nextStartedActivity)
        assertTrue(account.access { home().single().done })
        account.coldStart()
        assertEquals(account.uid, AccountSession.restore(account.context)?.uid)
        assertTrue(account.access { home().single().done })
    }

    @Test fun refreshesOpenDetail() = NotificationJvmAccount().use { account ->
        val title = "Completion while stopped"
        val taskId = account.seedTask(title)
        val action = completeIntent(account, taskId, title)
        val open = ReminderNotificationIntents.openTask(account.context, account.uid, taskId)

        Robolectric.buildActivity(HomeActivity::class.java, open).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.setup()
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()
            val detail = requireNotNull(ShadowDialog.getLatestDialog())
            val label = detail.findViewById<TextView>(R.id.completeLabel)
            val taskTitle = detail.findViewById<TextView>(R.id.taskTitle)
            assertEquals(account.context.getString(R.string.task_detail_complete), label.text.toString())
            assertFalse(taskTitle.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG != 0)

            home.pause().stop()
            sendCompletion(account, taskId, action)
            assertNull(shadowOf(account.context).nextStartedActivity)
            home.restart().start().resume().postResume().visible()
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()

            assertSame(detail, ShadowDialog.getLatestDialog())
            assertTrue(detail.isShowing)
            assertEquals(account.context.getString(R.string.task_detail_uncomplete), label.text.toString())
            assertTrue(taskTitle.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG != 0)
        }
    }

    private fun completeIntent(account: NotificationJvmAccount, taskId: String, title: String): Intent {
        NotificationHelper.show(account.context, taskId, title, account.uid, canComplete = true)
        val posted = account.context.getSystemService(NotificationManager::class.java).activeNotifications.single()
        return shadowOf(posted.notification.actions.single().actionIntent).savedIntent
    }

    @SuppressLint("UnspecifiedRegisterReceiverFlag") // This JVM test runs on SDK 28.
    private fun sendCompletion(account: NotificationJvmAccount, taskId: String, intent: Intent) {
        val receiver = ReminderCompletionReceiver()
        val filter = IntentFilter(requireNotNull(intent.action)).apply {
            val uri = requireNotNull(intent.data)
            addDataScheme(requireNotNull(uri.scheme))
            addDataAuthority(requireNotNull(uri.authority), null)
        }
        val context = account.context
        val manager = context.getSystemService(NotificationManager::class.java)
        context.registerReceiver(receiver, filter)
        try {
            // Register the real receiver on the JVM in place of manifest dispatch by Android.
            context.sendBroadcast(Intent(intent).setComponent(null))
            val deadline = System.nanoTime() + SECONDS.toNanos(10)
            do {
                shadowOf(Looper.getMainLooper()).idle()
                if (manager.activeNotifications.none { it.tag == account.uid && it.id == taskId.hashCode() }) return
                Thread.sleep(10)
            } while (System.nanoTime() < deadline)
            error("Completion did not clear the notification")
        } finally {
            context.unregisterReceiver(receiver)
        }
    }
}
