package com.finalexam.to_do_list

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.home.HomeActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
class ReminderListRefreshTest {
    @Test fun completeFromDetail() = NotificationJvmAccount().use { account ->
        val target = "Việc cần hoàn thành"
        val remaining = "Việc còn lại"
        val targetId = account.seedTask(target)
        val remainingId = account.seedTask(remaining)
        account.access {
            sql.execSQL(
                "UPDATE tasks SET due_at = ? WHERE id IN (?, ?)",
                arrayOf<Any>(System.currentTimeMillis() - 1, targetId, remainingId)
            )
        }

        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            val main = shadowOf(Looper.getMainLooper())
            account.awaitRepositoryIdle()
            main.idle()
            activity.findViewById<View>(R.id.notifications).performClick()

            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            fun title(text: String) = content.descendants.filterIsInstance<TextView>().firstOrNull { it.text.toString() == text }

            assertNotNull(title(remaining))
            val targetTitle = requireNotNull(title(target))
            val card = generateSequence(targetTitle.parent as? View) { it.parent as? View }.first { it.isClickable }
            assertTrue(card.performClick())
            val detail = requireNotNull(ShadowDialog.getLatestDialog())
            assertTrue(detail.isShowing)
            assertEquals(target, detail.findViewById<TextView>(R.id.taskTitle).text.toString())
            assertTrue(detail.findViewById<View>(R.id.complete).performClick())
            // Completion posts a callback that requests a fresh list from Room.
            repeat(2) {
                account.awaitRepositoryIdle()
                main.idle()
            }

            assertFalse(detail.isShowing)
            assertNull(title(target))
            assertNotNull(title(remaining))
        }
    }
}
