package com.finalexam.to_do_list

import android.app.Application
import android.app.DatePickerDialog
import android.content.DialogInterface
import android.os.Looper
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.home.HomeActivity
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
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
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class CalendarWeekNavigationTest {
    @Test fun arrowsMoveOneWeekAcrossNewYearAndBack() = NotificationJvmAccount().use { account ->
        val december = LocalDate.of(2026, 12, 31)
        val january = LocalDate.of(2027, 1, 7)
        val decemberTask = "Việc ngày 31/12"
        val januaryTask = "Việc ngày 07/01"
        val dueDates = mapOf(account.seedTask(decemberTask) to december, account.seedTask(januaryTask) to january)
        account.access {
            transaction {
                dueDates.forEach { (id, date) ->
                    val dueAt = date.atTime(12, 0).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    sql.execSQL("UPDATE tasks SET due_at = ? WHERE id = ?", arrayOf<Any>(dueAt, id))
                }
            }
        }

        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            val main = shadowOf(Looper.getMainLooper())
            account.awaitRepositoryIdle()
            main.idle()

            fun content() = activity.findViewById<ViewGroup>(android.R.id.content)
            fun click(description: String) {
                assertTrue(content().descendants.single { it.contentDescription == description }.performClick())
            }

            val locale = Locale.forLanguageTag("vi-VN")
            val dayFormat = DateTimeFormatter.ofPattern("EEEE, dd MMMM", locale)
            fun assertSelectedDay(date: LocalDate, visibleTask: String, hiddenTask: String) {
                val heading = date.format(dayFormat).replaceFirstChar { it.titlecase(locale) }
                val texts = content().descendants.filterIsInstance<TextView>().map { it.text.toString() }.toList()
                assertTrue("Missing selected date: $heading", heading in texts)
                assertTrue("Missing task: $visibleTask", visibleTask in texts)
                assertFalse("Unexpected task: $hiddenTask", hiddenTask in texts)
            }

            click("Lịch")
            click("Chọn ngày")
            val picker = ShadowDialog.getLatestDialog() as DatePickerDialog
            picker.updateDate(december.year, december.monthValue - 1, december.dayOfMonth)
            picker.getButton(DialogInterface.BUTTON_POSITIVE).performClick()
            main.idle()
            assertSelectedDay(december, decemberTask, januaryTask)

            click("Tuần sau")
            assertSelectedDay(january, januaryTask, decemberTask)
            val januaryName = january.month.getDisplayName(TextStyle.FULL, locale)
            val monday = content().descendants.single { it.contentDescription == "4 $januaryName" }
            val weekStrip = monday.parent as ViewGroup
            assertEquals((4..10).map { "$it $januaryName" }, weekStrip.children.map { it.contentDescription.toString() }.toList())

            click("Tuần trước")
            assertSelectedDay(december, decemberTask, januaryTask)
        }
    }
}
