package com.finalexam.to_do_list

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.finalexam.to_do_list.model.local.relation.HomeTask
import com.finalexam.to_do_list.notification.NotificationPreferences
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
class ReminderSeenPreferencesTest {
    @Test fun deadlineChange() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val first = task("first", dueAt = 0L)
        val second = task("second", dueAt = 100L)
        val postponed = first.copy(dueAt = 200L)

        assertEquals(2, NotificationPreferences.unseenReminderCount(context, "owner", listOf(first, second)))
        NotificationPreferences.markRemindersSeen(context, "owner", listOf(first))
        assertEquals(1, NotificationPreferences.unseenReminderCount(context, "owner", listOf(first, second)))
        assertEquals(2, NotificationPreferences.unseenReminderCount(context, "owner", listOf(postponed, second)))

        NotificationPreferences.markRemindersSeen(context, "owner", listOf(postponed, second))
        assertEquals(0, NotificationPreferences.unseenReminderCount(context, "owner", listOf(postponed, second)))
        assertEquals(1, NotificationPreferences.unseenReminderCount(context, "owner", listOf(first, second)))
    }

    @Test fun accountCleanup() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val ownTask = task("same-id", dueAt = 100L)
        val otherTask = ownTask.copy(workspaceUid = "other")

        NotificationPreferences.markRemindersSeen(context, "owner", listOf(ownTask, otherTask))
        assertEquals(1, NotificationPreferences.unseenReminderCount(context, "other", listOf(otherTask)))
        NotificationPreferences.markRemindersSeen(context, "other", listOf(otherTask))

        NotificationPreferences.keepAccount(context, "owner")
        assertEquals(0, NotificationPreferences.unseenReminderCount(context, "owner", listOf(ownTask)))
        assertEquals(1, NotificationPreferences.unseenReminderCount(context, "other", listOf(otherTask)))
    }

    private fun task(id: String, dueAt: Long) = HomeTask(
        id = id,
        title = id,
        description = "",
        categoryId = "category",
        category = "",
        dueAt = dueAt,
        priority = 0,
        done = false,
        completedAt = null,
        createdAt = 0L,
        updatedAt = 0L,
        workspaceUid = "owner"
    )
}
