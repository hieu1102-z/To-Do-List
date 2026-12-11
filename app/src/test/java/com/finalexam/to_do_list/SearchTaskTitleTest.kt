package com.finalexam.to_do_list

import android.app.Application
import android.graphics.Paint
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.model.repository.completeReminderTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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
class SearchTaskTitleTest {
    @Test fun completedTitlesFollowSearchFiltersAndToggle() = NotificationJvmAccount().use { account ->
        val completed = "Ôn tập chương một"
        val open = "Ôn tập chương hai"
        val other = "Việc khác"
        val completedId = account.seedTask(completed)
        account.seedTask(open)
        account.seedTask(other)
        account.access { transaction { completeReminderTask(completedId) } }

        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()
            activity.findViewById<View>(R.id.search).performClick()

            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            fun title(text: String) = content.descendants.filterIsInstance<TextView>().singleOrNull { it.text.toString() == text }
            fun selectStatus(text: String) = requireNotNull(title(text)).performClick()
            fun assertTitle(text: String, done: Boolean) {
                val label = requireNotNull(title(text)) { "Missing result: $text" }
                assertEquals(text, done, label.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG != 0)
            }
            fun toggle(description: String) {
                content.descendants.filterIsInstance<CheckBox>().single { it.contentDescription == description }.performClick()
                // The toggle callback enqueues a second Room operation to refresh the results.
                repeat(2) {
                    account.awaitRepositoryIdle()
                    shadowOf(Looper.getMainLooper()).idle()
                }
            }

            content.descendants.filterIsInstance<EditText>().single().setText("Ôn tập")
            assertNull(title(other))
            assertTitle(completed, done = true)
            assertTitle(open, done = false)

            selectStatus("Đã xong")
            assertTitle(completed, done = true)
            assertNull(title(open))

            selectStatus("Chưa xong")
            assertTitle(open, done = false)
            assertNull(title(completed))
            toggle("Hoàn thành $open")
            assertNull(title(open))

            selectStatus("Đã xong")
            assertTitle(open, done = true)
            toggle("Bỏ hoàn thành $open")
            assertNull(title(open))

            selectStatus("Chưa xong")
            assertTitle(open, done = false)
        }
    }
}
