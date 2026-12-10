package com.finalexam.to_do_list

import android.app.Application
import android.app.Dialog
import android.app.NotificationManager
import android.content.Intent
import android.os.Looper
import android.widget.TextView
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.notification.NotificationHelper
import java.util.concurrent.TimeUnit.SECONDS
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class NotificationRouteTest {
    @Test fun warmTap() = NotificationJvmAccount().use { account ->
        val first = account.seedTask("First reminder")
        val latest = account.seedTask("Latest reminder")
        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.setup().pause().stop()

            home.newIntent(tap(account, first, "First reminder"))
            home.newIntent(tap(account, latest, "Latest reminder"))
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()
            assertFalse(ShadowDialog.getLatestDialog()?.isShowing == true)

            home.restart().start().resume().postResume().visible()
            val detail = detail(account, "Latest reminder")
            detail.onBackPressed()
            assertFalse(detail.isShowing)
            assertFalse(home.get().isFinishing)
        }
    }

    @Test fun coldTap() = NotificationJvmAccount().use { account ->
        account.seedTask("Other task")
        val target = account.seedTask("Cold reminder")
        account.coldStart()

        val tapped = tap(account, target, "Cold reminder")
        val entrance = Robolectric.buildActivity(HomeActivity::class.java, tapped).use { coldHome ->
            coldHome.get().setTheme(R.style.Theme_ToDoList)
            coldHome.create()
            assertTrue(coldHome.get().isFinishing)
            requireNotNull(shadowOf(account.context).nextStartedActivity)
        }
        assertEquals(MainActivity::class.java.name, entrance.component?.className)

        val preparedHome = Robolectric.buildActivity(MainActivity::class.java, entrance).use { main ->
            main.get().setTheme(R.style.Theme_ToDoList)
            main.setup()
            awaitLaunch(account)
        }
        assertEquals(HomeActivity::class.java.name, preparedHome.component?.className)

        Robolectric.buildActivity(HomeActivity::class.java, preparedHome).use { home ->
            home.get().setTheme(R.style.Theme_ToDoList)
            home.setup()
            detail(account, "Cold reminder")
            assertFalse(home.get().isFinishing)
        }
    }

    private fun tap(account: NotificationJvmAccount, taskId: String, title: String): Intent {
        val manager = account.context.getSystemService(NotificationManager::class.java)
        NotificationHelper.show(account.context, taskId, title, account.uid)
        val published = manager.activeNotifications.single { it.tag == account.uid && it.id == taskId.hashCode() }
        published.notification.contentIntent.send()
        return requireNotNull(shadowOf(account.context).nextStartedActivity)
    }

    private fun detail(account: NotificationJvmAccount, expectedTitle: String): Dialog {
        account.awaitRepositoryIdle()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = requireNotNull(ShadowDialog.getLatestDialog()) { "Task details did not open" }
        assertTrue(dialog.isShowing)
        assertEquals(expectedTitle, dialog.findViewById<TextView>(R.id.taskTitle).text.toString())
        return dialog
    }

    private fun awaitLaunch(account: NotificationJvmAccount): Intent {
        val timeout = System.nanoTime() + SECONDS.toNanos(10)
        do {
            shadowOf(Looper.getMainLooper()).idle()
            shadowOf(account.context).nextStartedActivity?.let { return it }
            Thread.sleep(10)
        } while (System.nanoTime() < timeout)
        error("MainActivity did not launch HomeActivity after preparing the account")
    }
}
