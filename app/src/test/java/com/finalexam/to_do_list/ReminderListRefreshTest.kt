package com.finalexam.to_do_list

import android.app.AlertDialog
import android.app.Application
import android.content.DialogInterface
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.notification.NotificationPreferences
import java.time.LocalDate
import java.time.ZoneId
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
    @Config(instrumentedPackages = ["com.finalexam.to_do_list.controller.home"])
    @Test fun upcomingGroups() = NotificationJvmAccount().use { account ->
        val today = LocalDate.of(2026, 12, 31)
        val zone = ZoneId.systemDefault()
        fun dueAt(days: Long, hours: Int, minutes: Int = 0) =
            today.plusDays(days).atTime(hours, minutes).atZone(zone).toInstant().toEpochMilli()

        val now = dueAt(0, 12)
        assertTrue(SystemClock.setCurrentTimeMillis(now))
        val overdue = "Việc quá hạn hôm nay"
        val laterToday = "Việc chiều nay"
        val tomorrow = "Việc ngày mai"
        val thirdDay = "Việc cuối ngày thứ ba"
        val fourthDay = "Việc đầu ngày thứ tư"
        val seventhDay = "Việc cuối ngày thứ bảy"
        val eighthDay = "Việc đầu ngày thứ tám"
        val completed = "Việc đã hoàn thành"
        val dismissed = "Việc đã ẩn nhắc nhở"
        val undated = "Việc chưa có hạn"
        val dueDates = mapOf(
            eighthDay to dueAt(8, 0),
            seventhDay to dueAt(7, 23, 59),
            fourthDay to dueAt(4, 0),
            thirdDay to dueAt(3, 23, 59),
            tomorrow to dueAt(1, 0),
            laterToday to dueAt(0, 16),
            overdue to dueAt(0, 9),
            completed to dueAt(2, 12),
            dismissed to dueAt(6, 12)
        )
        val taskIds = (dueDates.keys + undated).associateWith(account::seedTask)
        account.access {
            transaction {
                dueDates.forEach { (title, due) ->
                    sql.execSQL("UPDATE tasks SET due_at = ? WHERE id = ?", arrayOf<Any>(due, taskIds.getValue(title)))
                }
                sql.execSQL(
                    "UPDATE tasks SET is_done = 1, completed_at = ? WHERE id = ?",
                    arrayOf<Any>(now, taskIds.getValue(completed))
                )
            }
        }
        fun reminderKey(title: String) = "${account.uid}/${taskIds.getValue(title)}"
        NotificationPreferences.dismissReminders(account.context, setOf(reminderKey(dismissed)))

        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            val main = shadowOf(Looper.getMainLooper())
            account.awaitRepositoryIdle()
            main.idle()
            assertTrue(activity.findViewById<View>(R.id.notifications).performClick())

            val content = activity.findViewById<ViewGroup>(android.R.id.content)
            val headers = setOf("Sắp đến hạn", "Hôm nay", "3 ngày tới", "7 ngày tới")
            fun assertReminderRows(vararg expected: String) {
                val rows = content.descendants.filterIsInstance<TextView>().map { it.text.toString() }
                    .filter { it in headers || it in taskIds || it.endsWith(" công việc") }.toList()
                assertEquals(expected.toList(), rows)
            }
            fun clickText(text: String) {
                val view = content.descendants.filterIsInstance<TextView>().single { it.text.toString() == text }
                assertTrue(view.performClick())
            }
            fun confirmDeletion() {
                val dialog = ShadowDialog.getLatestDialog() as AlertDialog
                assertTrue(dialog.isShowing)
                assertTrue(dialog.getButton(DialogInterface.BUTTON_POSITIVE).performClick())
                main.idle()
                repeat(2) {
                    account.awaitRepositoryIdle()
                    main.idle()
                }
            }

            assertReminderRows(
                "1 công việc", overdue, "Sắp đến hạn",
                "Hôm nay", "1 công việc", laterToday,
                "3 ngày tới", "2 công việc", tomorrow, thirdDay,
                "7 ngày tới", "2 công việc", fourthDay, seventhDay
            )

            clickText("Chọn")
            for (title in listOf(laterToday, tomorrow, seventhDay)) {
                val checkBox = content.descendants.single { it.contentDescription == "Chọn thông báo $title" }
                assertTrue(checkBox.performClick())
            }
            clickText("Xóa đã chọn")
            confirmDeletion()

            assertReminderRows(
                "1 công việc", overdue, "Sắp đến hạn",
                "Hôm nay", "0 công việc",
                "3 ngày tới", "1 công việc", thirdDay,
                "7 ngày tới", "1 công việc", fourthDay
            )
            assertEquals(
                setOf(dismissed, laterToday, tomorrow, seventhDay).map(::reminderKey).toSet(),
                NotificationPreferences.dismissedReminders(account.context)
            )

            clickText("Xóa tất cả")
            confirmDeletion()

            assertReminderRows(
                "0 công việc", "Sắp đến hạn",
                "Hôm nay", "0 công việc", "3 ngày tới", "0 công việc", "7 ngày tới", "0 công việc"
            )
            assertEquals(
                setOf(dismissed, overdue, laterToday, tomorrow, thirdDay, fourthDay, seventhDay).map(::reminderKey).toSet(),
                NotificationPreferences.dismissedReminders(account.context)
            )

            assertTrue(SystemClock.setCurrentTimeMillis(dueAt(1, 12)))
            clickText("Chọn")
            assertReminderRows(
                "0 công việc", "Sắp đến hạn",
                "Hôm nay", "0 công việc", "3 ngày tới", "0 công việc", "7 ngày tới", "1 công việc", eighthDay
            )
        }
    }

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
