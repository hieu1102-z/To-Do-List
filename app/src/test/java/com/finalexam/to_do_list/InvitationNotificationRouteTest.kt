package com.finalexam.to_do_list

import android.app.Application
import android.app.Dialog
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.WorkspaceSync
import com.finalexam.to_do_list.notification.InvitationNotificationIntent
import com.finalexam.to_do_list.notification.ReminderNotificationIntents
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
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
class InvitationNotificationRouteTest {
    @Test fun opensHomeWithAnAccountSpecificRoute() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val intent = InvitationNotificationIntent.openInbox(context, "user/one")
        val other = InvitationNotificationIntent.openInbox(context, "user/two")
        val reminder = ReminderNotificationIntents.openTask(context, "user/one", "task")

        assertEquals(HomeActivity::class.java.name, intent.component?.className)
        assertEquals("user/one", InvitationNotificationIntent.targetUid(intent))
        assertFalse(intent.filterEquals(other))
        assertNull(InvitationNotificationIntent.targetUid(reminder))
        assertNull(InvitationNotificationIntent.targetUid(Intent(intent).setAction(Intent.ACTION_MAIN)))
        assertNull(ReminderNotificationIntents.taskTarget(intent))
    }

    @Test fun coldTap() = NotificationJvmAccount().use { account ->
        assumeTrue(WorkspaceSync.configured)
        account.coldStart()
        val tapped = InvitationNotificationIntent.openInbox(account.context, account.uid)
        val state = Bundle()
        Robolectric.buildActivity(HomeActivity::class.java, tapped).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.setup()
            assertEquals(account.uid, AccountSession.current(account.context)?.uid)
            inbox().dismiss()
            home.saveInstanceState(state)
        }

        Robolectric.buildActivity(HomeActivity::class.java, tapped).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.create(state).start().resume().postResume().visible()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)
        }
    }

    @Test fun warmTap() = NotificationJvmAccount().use { account ->
        assumeTrue(WorkspaceSync.configured)
        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.setup().pause().stop()
            home.newIntent(InvitationNotificationIntent.openInbox(account.context, "different-account"))
            home.restart().start().resume().postResume().visible()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)

            val tapped = InvitationNotificationIntent.openInbox(account.context, account.uid)
            home.newIntent(tapped)
            val open = inbox()
            home.newIntent(tapped)
            assertSame(open, inbox())
        }
    }

    private fun inbox(): Dialog {
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = requireNotNull(ShadowDialog.getLatestDialog())
        assertTrue(dialog.isShowing)
        assertEquals("Lời mời danh mục", dialog.findViewById<TextView>(R.id.heading).text.toString())
        return dialog
    }
}
