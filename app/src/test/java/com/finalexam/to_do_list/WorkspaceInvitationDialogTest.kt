package com.finalexam.to_do_list

import android.app.Application
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.auth.RegisterActivity
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.controller.home.WorkspaceDialogs
import com.finalexam.to_do_list.model.repository.WorkspaceSync
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class WorkspaceInvitationDialogTest {
    @SQLiteMode(SQLiteMode.Mode.NATIVE)
    @Test fun verifyGate() = NotificationJvmAccount(emailVerified = false).use { account ->
        assumeTrue(WorkspaceSync.configured)
        val main = shadowOf(Looper.getMainLooper())
        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            account.awaitRepositoryIdle()
            main.idle()

            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            assertTrue(content.descendants.single { it.contentDescription == "Cá nhân" }.performClick())
            val invitationLabel = content.descendants.filterIsInstance<TextView>()
                .single { it.text.toString() == "Lời mời danh mục" }
            assertTrue((invitationLabel.parent.parent as ViewGroup).performClick())
            main.idle()

            val gate = requireNotNull(ShadowDialog.getLatestDialog())
            assertTrue(gate.isShowing)
            assertEquals("Xác minh email", gate.findViewById<TextView>(R.id.heading).text.toString())
            assertEquals(0, gate.findViewById<ViewGroup>(R.id.options).childCount)
            assertEquals("Đóng", gate.findViewById<Button>(R.id.secondary).text.toString())
            assertFalse(gate.findViewById<Button>(R.id.extra).isShown)
            val verify = gate.findViewById<Button>(R.id.primary)
            assertEquals("Xác minh", verify.text.toString())
            assertTrue(verify.performClick())
            val screen = requireNotNull(shadowOf(account.context).nextStartedActivity)
            assertEquals(RegisterActivity::class.java.name, screen.component?.className)
            assertTrue(screen.getBooleanExtra(RegisterActivity.EXTRA_VERIFY_ONLY, false))
        }
    }

    @Test fun newInvitationAppearsInOpenInboxAfterDecline() {
        var selected: String? = null
        val declined = "Đã từ chối" to { selected = "first" }
        val pending = "Đang chờ" to { selected = "second" }
        val updates = MutableStateFlow(Result.success(listOf(declined)))
        val main = shadowOf(Looper.getMainLooper())

        Robolectric.buildActivity(ComponentActivity::class.java).use { controller ->
            val activity = controller.get()
            activity.setTheme(R.style.Theme_ToDoList)
            controller.setup()
            WorkspaceDialogs(activity).liveChoices("Lời mời danh mục", "Đang tải…", updates,
                retry = {}, failureMessage = { error(it) })
            main.idle()
            val dialog = requireNotNull(ShadowDialog.getLatestDialog())
            val options = dialog.findViewById<LinearLayout>(R.id.options)
            fun button(index: Int) = options.getChildAt(index) as Button
            assertEquals("Đã từ chối", button(0).text.toString())

            updates.value = Result.success(listOf(pending, declined))
            main.idle()

            assertSame(dialog, ShadowDialog.getLatestDialog())
            assertEquals(2, options.childCount)
            assertEquals("Đang chờ", button(0).text.toString())
            button(0).performClick()
            main.idle()
            assertEquals("second", selected)
            assertFalse(dialog.isShowing)
            assertEquals(0, updates.subscriptionCount.value)
        }
    }
}
