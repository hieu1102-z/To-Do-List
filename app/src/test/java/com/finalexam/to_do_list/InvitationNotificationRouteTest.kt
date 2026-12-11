package com.finalexam.to_do_list

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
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

    @Test fun coldTapRestoresOnlyAnOpenPage() = NotificationJvmAccount().use { account ->
        assumeTrue(WorkspaceSync.configured)
        account.coldStart()
        val tapped = InvitationNotificationIntent.openInbox(account.context, account.uid)
        val openState = Bundle()
        Robolectric.buildActivity(HomeActivity::class.java, tapped).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.setup()
            assertEquals(account.uid, AccountSession.current(account.context)?.uid)
            inbox(home.get())
            home.saveInstanceState(openState)
        }

        val closedState = Bundle()
        Robolectric.buildActivity(HomeActivity::class.java, tapped).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.create(openState).start().resume().postResume().visible()
            inbox(home.get())
            home.get().onBackPressedDispatcher.onBackPressed()
            assertPersonalScreen(home.get())
            home.saveInstanceState(closedState)
        }

        Robolectric.buildActivity(HomeActivity::class.java, tapped).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.create(closedState).start().resume().postResume().visible()
            drain(account)
            assertNull(home.get().findViewById<View>(R.id.workspace_list_page))
        }
    }

    @Test fun warmNotificationTap() = NotificationJvmAccount().use { account ->
        assumeTrue(WorkspaceSync.configured)
        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            val window = activity.findViewById<ViewGroup>(android.R.id.content)
            assertTrue(window.descendants.single { it.contentDescription == "Danh mục" }.performClick())
            home.pause().stop()
            val mismatched = InvitationNotificationIntent.openInbox(account.context, "different-account")
            home.newIntent(mismatched)
            home.restart().start().resume().postResume().visible()
            drain(account)
            assertNull(activity.findViewById<View>(R.id.workspace_list_page))

            val tapped = InvitationNotificationIntent.openInbox(account.context, account.uid)
            home.newIntent(tapped)
            val open = inbox(activity)
            home.newIntent(tapped)
            home.newIntent(mismatched)
            WorkspaceSync.changed()
            drain(account)
            assertSame(open, inbox(activity))

            assertTrue(open.descendants.single { it.contentDescription == "Quay lại" }.performClick())
            assertPersonalScreen(activity)

            home.newIntent(tapped)
            assertTrue(inbox(activity).descendants.single { it.contentDescription == "Danh mục" }.performClick())
            drain(account)
            assertNull(activity.findViewById<View>(R.id.workspace_list_page))
            assertTrue(window.descendants.single { it.contentDescription == "Danh mục" }.isSelected)
        }
    }

    private fun inbox(activity: HomeActivity): ViewGroup {
        shadowOf(Looper.getMainLooper()).idle()
        val page = requireNotNull(activity.findViewById<ViewGroup>(R.id.workspace_list_page))
        assertEquals("Lời mời danh mục", page.findViewById<TextView>(R.id.workspace_list_title).text.toString())
        assertTrue(activity.findViewById<View>(R.id.personalNavigation).isSelected)
        return page
    }

    private fun assertPersonalScreen(activity: HomeActivity) {
        assertNull(activity.findViewById<View>(R.id.workspace_list_page))
        assertTrue(activity.findViewById<View>(R.id.personalNavigation).isSelected)
        assertTrue(activity.findViewById<ViewGroup>(android.R.id.content).descendants.filterIsInstance<TextView>()
            .any { it.text.toString() == "Lời mời danh mục" && it.isShown })
    }

    private fun drain(account: NotificationJvmAccount) {
        repeat(3) {
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
