package com.finalexam.to_do_list

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.WorkspaceSync
import com.finalexam.to_do_list.model.repository.defaultCategoryId
import com.finalexam.to_do_list.model.repository.taskFields
import com.finalexam.to_do_list.model.repository.uuid
import com.finalexam.to_do_list.notification.NotificationPreferences
import org.junit.Assert.assertEquals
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
import org.robolectric.util.ReflectionHelpers

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE, qualifiers = "mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class NotificationBadgeTest {
    @Test fun totalsAndReadState() = NotificationJvmAccount().use { account ->
        NotificationPreferences.setEnabled(account.context, false)
        val taskIds = listOf("Nhắc thứ nhất", "Nhắc thứ hai", "Việc chưa có hạn").map(account::seedTask)
        val dueAt = System.currentTimeMillis() - 1_000L
        account.access {
            sql.execSQL("UPDATE tasks SET due_at=? WHERE id IN (?,?)", arrayOf(dueAt, taskIds[0], taskIds[1]))
            taskIds.take(2).forEach { taskId ->
                enqueue(defaultCategoryId(uid), "TASK", taskId, "UPDATE", 1, mapOf("title" to "Bản nháp"))
                val command = commands().last()
                failed(command, "REVISION_CONFLICT", retry = false)
            }
            val setup = commands().single { envelope(it)["kind"] == "ENSURE_DEFAULT_CATEGORY" }
            failed(setup, "INVALID_ARGUMENT", retry = false)
        }

        Robolectric.buildActivity(HomeActivity::class.java).use { controller ->
            val activity = controller.get().apply { setTheme(R.style.Theme_ToDoList) }
            controller.setup()
            drain(account)

            // The cached account fixture has no Firebase. Supply the confirmed INBOX count at the view boundary.
            ReflectionHelpers.setField(activity, "invitationCount", 1)
            ReflectionHelpers.callInstanceMethod<Unit>(activity, "renderBadgeViews")
            activity.assertBadge(R.id.notificationBadge, "2")
            activity.assertBadge(R.id.personalNavigationBadge, "6")

            for (tab in listOf("Lịch", "Danh mục", "Cá nhân")) {
                activity.clickNavigation(tab)
                drain(account)
                activity.assertBadge(R.id.personalNavigationBadge, "6")
            }
            activity.assertBadge(R.id.personalReminderBadge, "2")
            activity.assertBadge(R.id.personalInvitationBadge, "1")
            activity.assertBadge(R.id.personalConflictBadge, "3")

            assertTrue(activity.badgeOwner(R.id.personalConflictBadge).performClick())
            drain(account)
            val syncPage = requireNotNull(activity.findViewById<ViewGroup>(R.id.workspace_list_page))
            assertEquals("Vấn đề đồng bộ", syncPage.findViewById<TextView>(R.id.workspace_list_title).text.toString())
            assertTrue(syncPage.descendants.filterIsInstance<TextView>()
                .any { it.text.toString() == "Thay đổi danh mục" })
            assertEquals(2, syncPage.detailButtons().size)
            activity.onBackPressedDispatcher.onBackPressed()
            activity.assertBadge(R.id.personalConflictBadge, "3")
            activity.assertBadge(R.id.personalNavigationBadge, "6")

            assertTrue(activity.badgeOwner(R.id.personalReminderBadge).performClick())
            activity.assertBadge(R.id.personalNavigationBadge, "4")
            activity.onBackPressedDispatcher.onBackPressed()
            activity.assertBadge(R.id.personalReminderBadge, null)
            activity.assertBadge(R.id.personalNavigationBadge, "4")

            assertTrue(activity.badgeOwner(R.id.personalConflictBadge).performClick())
            drain(account)
            val updatedSyncPage = requireNotNull(activity.findViewById<ViewGroup>(R.id.workspace_list_page))
            assertTrue(updatedSyncPage.detailButtons().first().performClick())
            val comparison = requireNotNull(ShadowDialog.getLatestDialog())
            assertTrue(comparison.isShowing)
            val discard = comparison.findViewById<ViewGroup>(android.R.id.content).descendants.filterIsInstance<Button>()
                .single { it.text.toString() == "Bỏ thay đổi" }
            assertTrue(discard.performClick())
            drain(account)
            assertEquals(1, updatedSyncPage.detailButtons().size)
            activity.onBackPressedDispatcher.onBackPressed()
            activity.assertBadge(R.id.personalConflictBadge, "2")
            activity.assertBadge(R.id.personalNavigationBadge, "3")

            activity.clickNavigation("Trang chủ")
            activity.assertBadge(R.id.notificationBadge, null)
            account.access {
                sql.execSQL("UPDATE tasks SET due_at=? WHERE id=?", arrayOf(dueAt + 300_000L, taskIds[0]))
            }
            WorkspaceSync.changed()
            drain(account)
            activity.assertBadge(R.id.notificationBadge, "1")
            activity.assertBadge(R.id.personalNavigationBadge, "4")
            assertTrue(activity.findViewById<View>(R.id.notifications).performClick())
            activity.onBackPressedDispatcher.onBackPressed()
            activity.assertBadge(R.id.notificationBadge, null)
            activity.assertBadge(R.id.personalNavigationBadge, "3")
        }

        account.coldStart()
        checkNotNull(AccountSession.restore(account.context))
        Robolectric.buildActivity(HomeActivity::class.java).use { controller ->
            val activity = controller.get().apply { setTheme(R.style.Theme_ToDoList) }
            controller.setup()
            drain(account)
            activity.assertBadge(R.id.notificationBadge, null)
            activity.assertBadge(R.id.personalNavigationBadge, "2")
        }
    }

    @Test fun cappedBadgesFitAndExposeTheActualCount() = NotificationJvmAccount().use { account ->
        val now = System.currentTimeMillis()
        account.access {
            transaction {
                repeat(101) { index ->
                    upsert("tasks", taskFields("Việc ${index + 1}", "", 2, now, "NONE") + mapOf(
                        "id" to uuid(), "category_id" to defaultCategoryId(uid), "created_by_uid" to uid,
                        "created_at" to now, "client_updated_at" to now
                    ))
                }
            }
        }
        Robolectric.buildActivity(HomeActivity::class.java).use { controller ->
            val activity = controller.get().apply { setTheme(R.style.Theme_ToDoList) }
            controller.setup()
            drain(account)

            val content = activity.findViewById<View>(android.R.id.content)
            content.measure(View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(800, View.MeasureSpec.EXACTLY))
            content.layout(0, 0, 360, 800)

            for (id in listOf(R.id.notificationBadge, R.id.personalNavigationBadge)) {
                activity.assertBadge(id, "99+")
                val badge = activity.findViewById<TextView>(id)
                val lines = requireNotNull(badge.layout)
                assertEquals(1, lines.lineCount)
                assertEquals(0, lines.getEllipsisCount(0))
                val textWidth = badge.width - badge.compoundPaddingLeft - badge.compoundPaddingRight
                assertTrue(lines.getLineWidth(0) <= textWidth + 1)
            }
            assertEquals("101 nhắc nhở chưa xem",
                ViewCompat.getStateDescription(activity.findViewById<View>(R.id.notifications)).toString())
            assertEquals("101 mục đang chờ",
                ViewCompat.getStateDescription(activity.badgeOwner(R.id.personalNavigationBadge)).toString())
        }
    }

    private fun HomeActivity.assertBadge(id: Int, expected: String?) {
        val badge = requireNotNull(findViewById<TextView>(id))
        assertEquals(if (expected == null) View.GONE else View.VISIBLE, badge.visibility)
        if (expected != null) assertEquals(expected, badge.text.toString())
    }

    private fun HomeActivity.badgeOwner(id: Int): View =
        generateSequence(findViewById<View>(id)) { it.parent as? View }.first { it.isClickable }

    private fun ViewGroup.detailButtons() = descendants.filterIsInstance<Button>()
        .filter { it.text.toString() == "Chi tiết" }.toList()

    private fun HomeActivity.clickNavigation(label: String) {
        val content = findViewById<ViewGroup>(android.R.id.content)
        assertTrue(content.descendants.single { it.contentDescription == label }.performClick())
    }

    private fun drain(account: NotificationJvmAccount) {
        repeat(3) {
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()
        }
    }
}
