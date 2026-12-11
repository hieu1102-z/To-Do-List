package com.finalexam.to_do_list

import android.app.Application
import android.os.Bundle
import android.os.Looper
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.auth.RegisterActivity
import com.finalexam.to_do_list.controller.home.AddTaskActivity
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.controller.home.WorkspaceDialogs
import com.finalexam.to_do_list.model.repository.WorkspaceSync
import com.finalexam.to_do_list.model.repository.rows
import com.finalexam.to_do_list.model.repository.taskFields
import com.finalexam.to_do_list.model.repository.uuid
import com.finalexam.to_do_list.notification.ReminderNotificationIntents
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
            assertEquals("Để sau", gate.findViewById<Button>(R.id.secondary).text.toString())
            assertFalse(gate.findViewById<Button>(R.id.extra).isShown)
            val verify = gate.findViewById<Button>(R.id.primary)
            assertEquals("Xác minh email", verify.text.toString())
            assertTrue(verify.performClick())
            val screen = requireNotNull(shadowOf(account.context).nextStartedActivity)
            assertEquals(RegisterActivity::class.java.name, screen.component?.className)
            assertTrue(screen.getBooleanExtra(RegisterActivity.EXTRA_VERIFY_ONLY, false))
        }
    }

    @SQLiteMode(SQLiteMode.Mode.NATIVE)
    @Test fun verifySharedAccess(): Unit = NotificationJvmAccount(emailVerified = false).use { account ->
        val (sharedCategoryId, sharedTaskId) = account.access {
            transaction {
                createCategory("Cá nhân riêng")
                val shared = createCategory("Danh mục đã chia sẻ")
                val member = uuid()
                upsert("users", mapOf("uid" to member, "email" to "", "email_key" to "", "full_name" to "Thành viên"))
                upsert("category_members", mapOf("category_id" to shared, "user_uid" to member,
                    "role" to "VIEWER", "status" to "ACTIVE", "joined_at" to 10))
                val task = uuid()
                upsert("tasks", taskFields("Nội dung bị khóa", "", 2, null, "NONE") + mapOf(
                    "id" to task, "category_id" to shared, "created_by_uid" to uid,
                    "created_at" to 10, "client_updated_at" to 10
                ))
                shared to task
            }
        }
        val main = shadowOf(Looper.getMainLooper())
        fun drain() {
            repeat(3) {
                account.awaitRepositoryIdle()
                main.idle()
            }
        }
        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            drain()
            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            fun texts() = content.descendants.filterIsInstance<TextView>().map { it.text.toString() }.toList()
            fun gate() = requireNotNull(ShadowDialog.getLatestDialog()).also {
                assertTrue(it.isShowing)
                assertEquals("Xác minh email", it.findViewById<TextView>(R.id.heading).text.toString())
                assertEquals(activity.getString(R.string.sharing_verification_required),
                    it.findViewById<TextView>(R.id.message).text.toString())
            }

            assertFalse("Nội dung bị khóa" in texts())
            assertTrue(content.descendants.single { it.contentDescription == "Danh mục" }.performClick())
            drain()
            assertFalse(texts().any { it.contains("Danh mục đã chia sẻ") })
            val lockedTile = content.descendants.filterIsInstance<Button>()
                .single { it.text.toString() == activity.getString(R.string.category_shared_locked) }
            assertTrue(lockedTile.performClick())
            val lockedPrompt = gate()
            lockedTile.performClick()
            assertSame(lockedPrompt, gate())
            lockedPrompt.findViewById<Button>(R.id.secondary).performClick()

            assertTrue(content.descendants.single { it.contentDescription == "Tùy chọn danh mục Cá nhân riêng" }.performClick())
            val settings = requireNotNull(ShadowDialog.getLatestDialog())
            assertTrue(settings.findViewById<Button>(R.id.share).performClick())
            gate().findViewById<Button>(R.id.secondary).performClick()
            settings.dismiss()

            home.newIntent(ReminderNotificationIntents.openTask(account.context, account.uid, sharedTaskId))
            drain()
            gate().dismiss()
        }
        val state = Bundle().apply {
            putString("category", sharedCategoryId)
            putString("categoryUid", account.uid)
        }
        Robolectric.buildActivity(AddTaskActivity::class.java).use { add ->
            val activity = add.get().apply { setTheme(R.style.Theme_ToDoList) }
            add.create(state).start().resume().postResume().visible()
            drain()
            val input = activity.findViewById<EditText>(R.id.taskTitle).apply { setText("Tiêu đề đang nhập") }
            val destination = activity.findViewById<Spinner>(R.id.categories)
            assertEquals(activity.getString(R.string.category_shared_locked), destination.selectedItem)
            val gate = requireNotNull(ShadowDialog.getLatestDialog())
            assertTrue(gate.isShowing)
            assertEquals("Xác minh email", gate.findViewById<TextView>(R.id.heading).text.toString())
            gate.findViewById<Button>(R.id.secondary).performClick()

            assertTrue(activity.findViewById<Button>(R.id.save).performClick())
            assertTrue(requireNotNull(ShadowDialog.getLatestDialog()).isShowing)
            drain()
            assertEquals("Tiêu đề đang nhập", input.text.toString())
            assertTrue(account.access { sql.rows("SELECT id FROM tasks WHERE title=?", "Tiêu đề đang nhập").isEmpty() })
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
