package com.finalexam.to_do_list

import android.app.Application
import android.graphics.Paint
import android.os.Looper
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.model.repository.completeReminderTask
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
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
class CalendarTaskTitleTest {
    @Test fun completedTitlesFollowCalendarCheckboxes() = NotificationJvmAccount().use { account ->
        val completed = "Việc đã xong hôm nay"
        val open = "Việc cần làm hôm nay"
        val completedId = account.seedTask(completed)
        val openId = account.seedTask(open)
        val noon = LocalDate.now().atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
        account.access {
            transaction {
                sql.execSQL(
                    "UPDATE tasks SET due_at = ? WHERE id IN (?, ?)",
                    arrayOf<Any>(noon, completedId, openId)
                )
                completeReminderTask(completedId)
            }
        }

        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            val main = shadowOf(Looper.getMainLooper())
            account.awaitRepositoryIdle()
            main.idle()
            activity.findViewById<ViewGroup>(R.id.navigation).descendants
                .single { it.contentDescription == "Lịch" }.performClick()

            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            fun assertTitle(text: String, done: Boolean) {
                val title = content.descendants.filterIsInstance<TextView>().single { it.text.toString() == text }
                assertEquals(text, done, title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG != 0)
            }
            fun toggle(description: String) {
                content.descendants.filterIsInstance<CheckBox>().single { it.contentDescription == description }.performClick()
                // The toggle and the subsequent calendar reload each finish on the main looper.
                repeat(2) {
                    account.awaitRepositoryIdle()
                    main.idle()
                }
            }

            assertTitle(completed, done = true)
            assertTitle(open, done = false)
            toggle("Hoàn thành $open")
            assertTitle(open, done = true)
            toggle("Bỏ hoàn thành $open")
            assertTitle(open, done = false)
            assertTitle(completed, done = true)
        }
    }
}
