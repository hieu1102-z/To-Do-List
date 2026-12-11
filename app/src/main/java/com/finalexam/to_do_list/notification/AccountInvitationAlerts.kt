package com.finalexam.to_do_list.notification

import android.content.Context
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.Row
import com.finalexam.to_do_list.model.repository.long
import com.finalexam.to_do_list.model.repository.string

internal object AccountInvitationAlerts {
    private fun prefs(context: Context) = context.getSharedPreferences("invitation_alerts", Context.MODE_PRIVATE)

    @Synchronized
    fun reconcile(context: Context, session: AccountSession, rows: List<Row>, now: Long = System.currentTimeMillis()) {
        if (AccountSession.current(context) !== session) return
        val pending = rows.asSequence()
            .filter { it.string("status") == "PENDING" && it.long("expires_at") > now }
            .map { it.string("id") }
            .filter(String::isNotBlank)
            .toSet()
        val preferences = prefs(context)
        val notified = preferences.getStringSet(session.uid, emptySet()).orEmpty()
        val stillPending = notified.intersect(pending)
        val newCount = pending.size - stillPending.size
        val posted = newCount > 0 && InvitationNotifications.show(context, session.uid, newCount)
        if (!posted && (stillPending != notified || pending.isEmpty())) cancel(context, session.uid)

        val remembered = if (posted) pending else stillPending
        if (remembered == notified) return
        preferences.edit().apply {
            if (remembered.isEmpty()) remove(session.uid) else putStringSet(session.uid, remembered)
        }.apply()
    }

    @Synchronized
    fun cancel(context: Context, uid: String) = InvitationNotifications.cancel(context, uid)

    @Synchronized
    fun keepAccount(context: Context, uid: String) {
        val preferences = prefs(context)
        val otherAccounts = preferences.all.keys - uid
        if (otherAccounts.isEmpty()) return
        preferences.edit().apply { otherAccounts.forEach { remove(it) } }.apply()
    }
}
