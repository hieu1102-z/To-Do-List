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
import com.finalexam.to_do_list.model.repository.uuid
import com.finalexam.to_do_list.util.TaskFilter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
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
class TaskDetailTitleTest {
    @Test fun parentAndChildrenUseOwnState() = NotificationJvmAccount().use { account ->
        val taskId = account.seedTask("Việc chính")
        val doneChild = "Việc con đã xong"
        val openChild = "Việc con chưa xong"
        account.access {
            transaction {
                completeReminderTask(taskId)
                val fields = mapOf("task_id" to taskId, "client_updated_at" to 10)
                upsert("subtasks", fields + mapOf("id" to uuid(), "title" to doneChild, "is_done" to 1))
                upsert("subtasks", fields + mapOf("id" to uuid(), "title" to openChild, "is_done" to 0))
            }
        }

        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            val main = shadowOf(Looper.getMainLooper())
            fun awaitUi() {
                account.awaitRepositoryIdle()
                main.idle()
            }

            home.setup()
            awaitUi()
            activity.findViewById<ViewGroup>(R.id.filters).descendants.filterIsInstance<TextView>()
                .single { it.text.toString() == TaskFilter.DONE.label }.performClick()
            activity.findViewById<ViewGroup>(R.id.taskList).getChildAt(0).performClick()
            awaitUi()

            val dialog = requireNotNull(ShadowDialog.getLatestDialog())
            val parentTitle = dialog.findViewById<TextView>(R.id.taskTitle)
            val children = dialog.findViewById<ViewGroup>(R.id.subtaskList)
            fun childTitle(text: String) = children.descendants.filterIsInstance<TextView>().single { it.text.toString() == text }
            fun toggle(description: String) {
                children.descendants.filterIsInstance<CheckBox>().single { it.contentDescription == description }.performClick()
                awaitUi()
                awaitUi()
            }

            assertTitle(parentTitle, done = true)
            assertTitle(childTitle(doneChild), done = true)
            assertTitle(childTitle(openChild), done = false)
            toggle("Hoàn thành $openChild")
            assertTitle(childTitle(openChild), done = true)
            toggle("Bỏ hoàn thành $openChild")
            assertTitle(childTitle(openChild), done = false)
            assertTitle(childTitle(doneChild), done = true)
            assertTitle(parentTitle, done = true)

            home.pause().stop()
            account.access {
                transaction {
                    upsert("tasks", mapOf("id" to taskId, "is_done" to 0, "completed_at" to null))
                }
            }
            home.restart().start().resume().postResume().visible()
            awaitUi()
            assertSame(dialog, ShadowDialog.getLatestDialog())
            assertTitle(parentTitle, done = false)
            assertTitle(childTitle(doneChild), done = true)
            assertTitle(childTitle(openChild), done = false)
        }
    }

    private fun assertTitle(title: TextView, done: Boolean) {
        assertEquals(title.text.toString(), done, title.paintFlags and Paint.STRIKE_THRU_TEXT_FLAG != 0)
    }
}
