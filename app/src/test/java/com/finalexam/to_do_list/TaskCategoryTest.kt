package com.finalexam.to_do_list

import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.widget.Button
import android.widget.EditText
import android.widget.Spinner
import android.widget.TextView
import com.finalexam.to_do_list.controller.home.AddTaskActivity
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.model.repository.CategoryRef
import com.finalexam.to_do_list.model.repository.WorkspaceRef
import com.finalexam.to_do_list.model.repository.defaultCategoryId
import com.finalexam.to_do_list.model.repository.rows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.ShadowPopupMenu

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TaskCategoryTest {
    @Test fun filtered() = NotificationJvmAccount().use { account ->
        val categoryId = seedCategory(account, "Công việc")
        val intent = startFromHome(account) { selectFilter(it, "Công việc") }

        withEditor(account, intent) { editor ->
            assertEquals("Công việc", categories(editor).selectedItem)
            save(editor, "Viết báo cáo")
            drain(account)
            assertEquals(categoryId, savedCategory(account, "Viết báo cáo"))
        }
    }

    @Test fun all() = NotificationJvmAccount().use { account ->
        seedCategory(account, "Công việc")
        val intent = startFromHome(account) { home ->
            selectFilter(home, "Công việc")
            selectFilter(home, home.getString(R.string.home_category_all))
        }

        withEditor(account, intent) { editor ->
            assertEquals("", categories(editor).selectedItem)
            save(editor, "Việc chưa phân loại")
            drain(account)
            assertEquals(defaultCategoryId(account.uid), savedCategory(account, "Việc chưa phân loại"))
        }
    }

    @Test fun rotate() = NotificationJvmAccount().use { account ->
        seedCategory(account, "Công việc")
        seedCategory(account, "Việc nhà")
        val intent = startFromHome(account) { selectFilter(it, "Công việc") }
        val changed = Bundle()
        withEditor(account, intent) { editor ->
            assertEquals("Công việc", categories(editor).selectedItem)
            val spinner = categories(editor)
            val homeCategory = (0 until spinner.count).single { spinner.getItemAtPosition(it) == "Việc nhà" }
            spinner.setSelection(homeCategory, false)
            drain(account)
            editor.saveInstanceState(changed)
        }

        val cleared = Bundle()
        withEditor(account, intent, changed) { editor ->
            assertEquals("Việc nhà", categories(editor).selectedItem)
            categories(editor).setSelection(0, false)
            drain(account)
            editor.saveInstanceState(cleared)
        }

        withEditor(account, intent, cleared) { editor ->
            assertEquals("", categories(editor).selectedItem)
        }
    }

    @Test fun removed() = NotificationJvmAccount().use { account ->
        val categoryId = seedCategory(account, "Công việc")
        val intent = startFromHome(account) { selectFilter(it, "Công việc") }
        account.access {
            transaction { upsert("categories", mapOf("id" to categoryId, "deleted_at" to 10)) }
        }

        withEditor(account, intent) { editor ->
            assertEquals(editor.get().getString(R.string.task_editor_choose_category_again), categories(editor).selectedItem)
            save(editor, "Không tự đổi danh mục")
            drain(account)
            assertNull(savedCategory(account, "Không tự đổi danh mục"))
        }
    }

    @Test fun otherAccount() = NotificationJvmAccount().use { account ->
        val localId = seedCategory(account, "Công việc")
        val intent = AddTaskActivity.createIntent(account.context, CategoryRef(WorkspaceRef("other-account"), localId))

        withEditor(account, intent) { editor ->
            assertEquals("", categories(editor).selectedItem)
        }
    }

    private fun startFromHome(account: NotificationJvmAccount, configureFilter: (HomeActivity) -> Unit): Intent =
        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            drain(account)
            configureFilter(activity)
            assertTrue(activity.findViewById<Button>(R.id.addTask).performClick())
            requireNotNull(shadowOf(account.context).nextStartedActivity).also {
                assertEquals(AddTaskActivity::class.java.name, it.component?.className)
            }
        }

    private fun selectFilter(home: HomeActivity, label: String) {
        assertTrue(home.findViewById<TextView>(R.id.categoryPicker).performClick())
        val popup = requireNotNull(ShadowPopupMenu.getLatestPopupMenu())
        val menu = popup.menu
        val item = (0 until menu.size()).map(menu::getItem).single { it.title.toString() == label }
        val shadow = Shadow.extract<ShadowPopupMenu>(popup)
        assertTrue(shadow.onMenuItemClickListener.onMenuItemClick(item))
        popup.dismiss()
    }

    private fun withEditor(
        account: NotificationJvmAccount,
        intent: Intent,
        state: Bundle? = null,
        block: (ActivityController<AddTaskActivity>) -> Unit,
    ) {
        Robolectric.buildActivity(AddTaskActivity::class.java, intent).use { editor ->
            editor.get().setTheme(R.style.Theme_ToDoList)
            editor.create(state).start().resume().postResume().visible()
            drain(account)
            block(editor)
        }
    }

    private fun categories(editor: ActivityController<AddTaskActivity>): Spinner = editor.get().findViewById(R.id.categories)

    private fun save(editor: ActivityController<AddTaskActivity>, title: String) {
        editor.get().findViewById<EditText>(R.id.taskTitle).setText(title)
        assertTrue(editor.get().findViewById<Button>(R.id.save).performClick())
    }

    private fun seedCategory(account: NotificationJvmAccount, label: String): String =
        account.access { transaction { createCategory(label) } }

    private fun savedCategory(account: NotificationJvmAccount, title: String): String? = account.access {
        sql.rows("SELECT category_id FROM tasks WHERE title=?", title).singleOrNull()?.get("category_id") as String?
    }

    private fun drain(account: NotificationJvmAccount) {
        repeat(3) {
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
