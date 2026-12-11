package com.finalexam.to_do_list

import android.app.Application
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.VectorDrawable
import android.os.Looper
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.Switch
import android.widget.TextView
import androidx.core.view.children
import androidx.core.view.descendants
import com.finalexam.to_do_list.controller.home.HomeActivity
import com.finalexam.to_do_list.notification.NotificationPreferences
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE, qualifiers = "mdpi")
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ProfileBellTest {
    @Test fun bells() = NotificationJvmAccount().use { account ->
        NotificationPreferences.setEnabled(account.context, true)

        Robolectric.buildActivity(HomeActivity::class.java).use { home ->
            val activity = home.get().apply { setTheme(R.style.Theme_ToDoList) }
            home.setup()
            val main = shadowOf(Looper.getMainLooper())
            account.awaitRepositoryIdle()
            main.idle()

            fun content() = activity.findViewById<ViewGroup>(android.R.id.content)
            fun text(label: String) = content().descendants.filterIsInstance<TextView>().single { it.text.toString() == label }
            fun row(label: String) = (text(label).parent.parent as ViewGroup)

            val homeBell = activity.findViewById<ImageView>(R.id.notifications)
            assertBellResource(homeBell)
            assertTrue(homeBell.performClick())
            assertTrue(text("Sắp đến hạn").isShown)
            activity.onBackPressedDispatcher.onBackPressed()

            assertTrue(content().descendants.single { it.contentDescription == "Cá nhân" }.performClick())
            val reminders = "Nhắc nhở của tôi"
            val notifications = "Bật thông báo"
            for (label in listOf(reminders, notifications)) {
                val icon = row(label).children.filterIsInstance<ImageView>().single()
                assertBellResource(icon)
                assertEquals(ImageView.ScaleType.CENTER, icon.scaleType)
                assertEquals(40, icon.layoutParams.width)
                assertEquals(40, icon.layoutParams.height)
                assertEquals(Color.rgb(80, 100, 238), requireNotNull(icon.imageTintList).defaultColor)
                val tile = icon.background as GradientDrawable
                assertEquals(Color.rgb(235, 239, 255), requireNotNull(tile.color).defaultColor)
                assertEquals(12f, tile.cornerRadius, 0f)
            }

            val toggle = row(notifications).children.filterIsInstance<Switch>().single()
            assertTrue(toggle.isChecked)
            toggle.performClick()
            assertFalse(toggle.isChecked)
            assertFalse(NotificationPreferences.isEnabled(account.context))
            account.awaitRepositoryIdle()
            main.idle()

            assertTrue(row(reminders).performClick())
            assertTrue(text("Sắp đến hạn").isShown)
            activity.onBackPressedDispatcher.onBackPressed()
            assertFalse(row(notifications).children.filterIsInstance<Switch>().single().isChecked)
        }
    }

    private fun assertBellResource(icon: ImageView) {
        val drawable = requireNotNull(icon.drawable)
        assertTrue(drawable is VectorDrawable)
        assertEquals(R.drawable.ic_bell, shadowOf(drawable).createdFromResId)
        assertEquals(24, drawable.intrinsicWidth)
        assertEquals(24, drawable.intrinsicHeight)
    }
}
