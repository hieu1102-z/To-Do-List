package com.finalexam.to_do_list

import android.app.Application
import android.app.Dialog
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.model.repository.WorkspaceSync
import com.finalexam.to_do_list.model.repository.taskFields
import com.finalexam.to_do_list.model.repository.uuid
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
@Config(sdk = [28], application = Application::class, manifest = Config.NONE, qualifiers = "mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class TaskParticipantTest {
    @Test fun actionsTrackUid(): Unit = NotificationJvmAccount().use { account ->
        val task = account.seedSharedTask()
        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            drain(account)

            val initial = activity.openTask(account)
            assertEquals("Chưa ai nhận", initial.participantNames())
            initial.assertAction(joined = false)

            account.join(task, task.peer)
            WorkspaceSync.changed()
            drain(account)
            assertTrue(initial.isShowing)
            assertEquals(sameName, initial.participantNames())
            val add = initial.assertAction(joined = false)
            assertTrailingButton(initial, add)

            assertTrue(add.performClick())
            assertFalse(add.isEnabled)
            drain(account)
            assertFalse(initial.isShowing)

            val joined = activity.openTask(account)
            assertEquals("$sameName, $sameName", joined.participantNames())
            val remove = joined.assertAction(joined = true)
            assertTrue(remove.performClick())
            assertFalse(remove.isEnabled)
            drain(account)
            assertFalse(joined.isShowing)

            val withdrawn = activity.openTask(account)
            assertEquals(sameName, withdrawn.participantNames())
            withdrawn.assertAction(joined = false)

            account.join(task, account.uid)
            WorkspaceSync.changed()
            drain(account)
            assertTrue(withdrawn.isShowing)
            assertEquals("$sameName, $sameName", withdrawn.participantNames())
            withdrawn.assertAction(joined = true)
        }
    }

    @Test fun viewerSeesNames() = NotificationJvmAccount().use { account ->
        val task = account.seedSharedTask(viewer = true)
        account.join(task, task.peer)
        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            drain(account)

            val detail = activity.openTask(account)
            assertEquals(sameName, detail.participantNames())
            assertEquals(View.GONE, detail.findViewById<ImageButton>(R.id.participantAction).visibility)
        }
    }

    private fun HomeActivity.openTask(account: NotificationJvmAccount): Dialog {
        assertTrue(findViewById<ViewGroup>(R.id.taskList).getChildAt(0).performClick())
        drain(account)
        return requireNotNull(ShadowDialog.getLatestDialog()).also { assertTrue(it.isShowing) }
    }

    private fun Dialog.participantNames(): String =
        findViewById<TextView>(R.id.participant).text.toString()

    private fun Dialog.assertAction(joined: Boolean): ImageButton =
        findViewById<ImageButton>(R.id.participantAction).apply {
            assertEquals(View.VISIBLE, visibility)
            assertTrue(isEnabled)
            assertEquals(if (joined) "Rút khỏi công việc" else "Nhận việc", contentDescription)
            val icon = if (joined) R.drawable.ic_task_participant_remove else R.drawable.ic_category_members_add
            assertEquals(icon, shadowOf(drawable).createdFromResId)
        }

    private fun assertTrailingButton(dialog: Dialog, button: ImageButton) {
        val row = dialog.findViewById<ViewGroup>(R.id.participantRow)
        val names = dialog.findViewById<TextView>(R.id.participant)
        // Exercise a multiline value independently of Robolectric's font metrics.
        val originalNames = names.text.toString()
        names.text = "$originalNames\n$originalNames"
        val width = 220
        row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
        row.layout(0, 0, width, row.measuredHeight)

        assertTrue(names.lineCount > 1)
        assertEquals(48, button.width)
        assertEquals(48, button.height)
        val margin = (button.layoutParams as ViewGroup.MarginLayoutParams).rightMargin
        assertEquals(row.width - row.paddingRight - margin, button.right)
        assertTrue(names.right <= button.left)
        names.text = originalNames
    }

    private fun NotificationJvmAccount.seedSharedTask(viewer: Boolean = false): SharedTask = access {
        transaction {
            val category = uuid()
            val task = uuid()
            val peer = uuid()
            val owner = if (viewer) peer else uid

            upsert("users", mapOf("uid" to uid, "full_name" to sameName))
            upsert("users", mapOf("uid" to peer, "email" to "", "email_key" to "", "full_name" to sameName))
            upsert("categories", mapOf("id" to category, "owner_uid" to owner, "name" to "Nhóm",
                "name_key" to "nhóm", "created_at" to 10, "client_updated_at" to 10))
            upsert("category_members", mapOf("category_id" to category, "user_uid" to uid,
                "role" to if (viewer) "VIEWER" else "OWNER", "status" to "ACTIVE", "joined_at" to 10))
            upsert("category_members", mapOf("category_id" to category, "user_uid" to peer,
                "role" to if (viewer) "OWNER" else "EDITOR", "status" to "ACTIVE", "joined_at" to 10))
            upsert("tasks", taskFields("Việc chung", "", 2, null, "NONE") + mapOf(
                "id" to task, "category_id" to category, "created_by_uid" to owner,
                "created_at" to 10, "client_updated_at" to 10))
            SharedTask(task, category, peer)
        }
    }

    private fun NotificationJvmAccount.join(task: SharedTask, participant: String) = access {
        upsert("task_participants", mapOf("task_id" to task.id, "category_id" to task.category,
            "user_uid" to participant, "joined_at" to 10))
    }

    private fun drain(account: NotificationJvmAccount) {
        repeat(3) {
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }

    private data class SharedTask(val id: String, val category: String, val peer: String)

    private companion object {
        const val sameName = "Nguyễn Thành Viên Có Tên Hiển Thị Dài"
    }
}
