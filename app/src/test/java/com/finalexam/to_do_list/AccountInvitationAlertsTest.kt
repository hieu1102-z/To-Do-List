package com.finalexam.to_do_list

import android.app.Application
import android.app.NotificationManager
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.Row
import com.finalexam.to_do_list.model.repository.pendingInboxExpiries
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

    @Test fun countsOnlyDistinctUnexpiredPendingInvitations() {
        val active = invitation("first")
        val snapshot = listOf(active, active, invitation("second", expiresAt = 250),
            invitation("declined", "REJECTED"), invitation("accepted", "ACCEPTED"),
            invitation("expired", expiresAt = 100), invitation(""), active - "id")

        assertEquals(mapOf("first" to 200L, "second" to 250L), pendingInboxExpiries(snapshot, now = 100))
        assertEquals(mapOf("second" to 250L), pendingInboxExpiries(snapshot, now = 200))
        assertTrue(pendingInboxExpiries(snapshot, now = 250).isEmpty())
    }

    @Test fun oncePerInvite() = NotificationJvmAccount().use { account ->
        val context = account.context
        val session = checkNotNull(AccountSession.current(context))
        val manager = context.getSystemService(NotificationManager::class.java)

        AccountInvitationAlerts.reconcile(context, session, setOf("first"))
        assertEquals(InvitationNotifications.tag(account.uid), manager.activeNotifications.single().tag)
        InvitationNotifications.cancel(context, account.uid)
        AccountInvitationAlerts.reconcile(context, session, setOf("first"))
        assertTrue(manager.activeNotifications.isEmpty())

        AccountInvitationAlerts.reconcile(context, session, setOf("second"))
        assertEquals(InvitationNotifications.tag(account.uid), manager.activeNotifications.single().tag)
        AccountInvitationAlerts.reconcile(context, session, emptySet())
        assertTrue(manager.activeNotifications.isEmpty())
    }

    @Test fun alertsWhenEnabled() = NotificationJvmAccount().use { account ->
        val context = account.context
        val session = checkNotNull(AccountSession.current(context))
        val manager = context.getSystemService(NotificationManager::class.java)
        val pending = setOf("new")
        shadowOf(manager).setNotificationsEnabled(false)
        AccountInvitationAlerts.reconcile(context, session, pending)
        assertTrue(manager.activeNotifications.isEmpty())

        shadowOf(manager).setNotificationsEnabled(true)
        AccountInvitationAlerts.reconcile(context, AccountSession(session.uid), pending)
        assertTrue(manager.activeNotifications.isEmpty())
        AccountInvitationAlerts.reconcile(context, session, pending)
        assertEquals(InvitationNotifications.tag(account.uid), manager.activeNotifications.single().tag)
    }
}
