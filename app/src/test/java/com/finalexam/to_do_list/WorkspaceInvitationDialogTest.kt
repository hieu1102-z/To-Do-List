package com.finalexam.to_do_list

import android.app.Application
import android.os.Looper
import android.widget.Button
import android.widget.LinearLayout
import androidx.activity.ComponentActivity
import com.finalexam.to_do_list.controller.home.WorkspaceDialogs
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
class WorkspaceInvitationDialogTest {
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
