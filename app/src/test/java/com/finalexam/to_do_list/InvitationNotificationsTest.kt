package com.finalexam.to_do_list

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import com.finalexam.to_do_list.notification.InvitationNotificationIntent
import com.finalexam.to_do_list.notification.InvitationNotifications
import com.finalexam.to_do_list.notification.NotificationPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
class InvitationNotificationsTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val manager get() = context.getSystemService(NotificationManager::class.java)

    @Test fun replacesInvitationAlertForTheSameAccountAndOpensThatInbox() {
        assertTrue(InvitationNotifications.show(context, "recipient", 1))
        assertTrue(InvitationNotifications.show(context, "recipient", 2))
        assertTrue(InvitationNotifications.show(context, "another-recipient", 1))

        val recipientTag = InvitationNotifications.tag("recipient")
        assertEquals(2, manager.activeNotifications.size)
        val notification = manager.activeNotifications.single { it.tag == recipientTag }.notification
        val channel = checkNotNull(manager.getNotificationChannel(notification.channelId))
        assertEquals(NotificationManager.IMPORTANCE_HIGH, channel.importance)
        assertEquals(
            context.getString(R.string.invitation_notification_message, 2),
            notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString()
        )
        assertTrue(notification.flags and Notification.FLAG_AUTO_CANCEL != 0)
        val tap = shadowOf(notification.contentIntent)
        assertTrue(tap.isImmutable)
        assertEquals("recipient", InvitationNotificationIntent.targetUid(tap.savedIntent))

        InvitationNotifications.cancel(context, "recipient")
        assertEquals(InvitationNotifications.tag("another-recipient"), manager.activeNotifications.single().tag)
    }

    @Test fun reportsWhenNotificationsAreBlocked() {
        NotificationPreferences.setEnabled(context, false)
        assertFalse(InvitationNotifications.show(context, "recipient", 1))
        NotificationPreferences.setEnabled(context, true)
        shadowOf(manager).setNotificationsEnabled(false)
        assertFalse(InvitationNotifications.show(context, "recipient", 1))
        shadowOf(manager).setNotificationsEnabled(true)
        manager.createNotificationChannel(NotificationChannel(
            "category_invitations", "Lời mời danh mục", NotificationManager.IMPORTANCE_NONE
        ))
        assertFalse(InvitationNotifications.show(context, "recipient", 1))
        assertTrue(manager.activeNotifications.isEmpty())
    }
}
