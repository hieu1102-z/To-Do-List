package com.finalexam.to_do_list

import android.app.Application
import android.app.NotificationManager
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.Row
import com.finalexam.to_do_list.notification.AccountInvitationAlerts
import com.finalexam.to_do_list.notification.InvitationNotifications
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
class AccountInvitationAlertsTest {
    private fun invitation(id: String, status: String = "PENDING", expiresAt: Long = 200): Row =
        mapOf("id" to id, "status" to status, "expires_at" to expiresAt)

    @Test fun oncePerInvite() = NotificationJvmAccount().use { account ->
        val context = account.context
        val session = checkNotNull(AccountSession.current(context))
        val manager = context.getSystemService(NotificationManager::class.java)
        val declined = invitation("first", "REJECTED")
        val expired = invitation("old", expiresAt = 100)

        AccountInvitationAlerts.reconcile(context, session, listOf(expired, invitation("first")), now = 100)
        assertEquals(InvitationNotifications.tag(account.uid), manager.activeNotifications.single().tag)
        InvitationNotifications.cancel(context, account.uid)
        AccountInvitationAlerts.reconcile(context, session, listOf(expired, invitation("first")), now = 100)
        assertTrue(manager.activeNotifications.isEmpty())

        AccountInvitationAlerts.reconcile(context, session, listOf(declined, invitation("second")), now = 100)
        assertEquals(InvitationNotifications.tag(account.uid), manager.activeNotifications.single().tag)
        AccountInvitationAlerts.reconcile(context, session, listOf(declined, invitation("second", "ACCEPTED")), now = 100)
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun alertsWhenEnabled() = NotificationJvmAccount().use { account ->
        val context = account.context
        val session = checkNotNull(AccountSession.current(context))
        val manager = context.getSystemService(NotificationManager::class.java)
        val pending = listOf(invitation("new"))
        shadowOf(manager).setNotificationsEnabled(false)
        AccountInvitationAlerts.reconcile(context, session, pending, now = 100)
        assertTrue(manager.activeNotifications.isEmpty())

        shadowOf(manager).setNotificationsEnabled(true)
        AccountInvitationAlerts.reconcile(context, AccountSession(session.uid), pending, now = 100)
        assertTrue(manager.activeNotifications.isEmpty())
        AccountInvitationAlerts.reconcile(context, session, pending, now = 100)
        assertEquals(InvitationNotifications.tag(account.uid), manager.activeNotifications.single().tag)
    }
}
