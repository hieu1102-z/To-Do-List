package com.finalexam.to_do_list.notification

import android.app.NotificationManager
import android.content.Context
import android.content.SharedPreferences
import androidx.core.app.NotificationManagerCompat
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.AccountWorkspace
import com.finalexam.to_do_list.model.repository.long
import com.finalexam.to_do_list.model.repository.rows
import com.finalexam.to_do_list.model.repository.string
import org.json.JSONObject

internal object AccountReminders {
    private data class Registration(val remindAt: Long, val mode: TaskReminderScheduler.Mode)

    // Rebuild future alarms after a process restart while avoiding replacement during routine syncs.
    private val registrations = mutableMapOf<String, MutableMap<String, Registration>>()

    private fun prefs(context: Context) = context.getSharedPreferences("account_reminders", Context.MODE_PRIVATE)

    private fun trackedReminders(preferences: SharedPreferences, uid: String): MutableMap<String, Long?> =
        when (val saved = preferences.all[uid]) {
            is Set<*> -> saved.filterIsInstance<String>().associateWith<String, Long?> { null }.toMutableMap()
            is String -> JSONObject(saved).let { entries ->
                entries.keys().asSequence().associateWith { id ->
                    if (entries.isNull(id)) null else entries.getLong(id)
                }.toMutableMap()
            }
            else -> mutableMapOf()
        }

    fun reconcile(context: Context, store: AccountWorkspace, justSaved: Pair<String, Long>? = null, rebuild: Boolean = false) {
        val session = AccountSession.current(context)?.takeIf { it.uid == store.uid } ?: return
        reconcileCurrentAccount(context, store, justSaved, rebuild) { AccountSession.current(context) === session }
    }

    @Synchronized
    internal fun reconcileCurrentAccount(
        context: Context,
        store: AccountWorkspace,
        justSaved: Pair<String, Long>? = null,
        rebuild: Boolean = false,
        currentTime: () -> Long = System::currentTimeMillis,
        isCurrentAccount: () -> Boolean = { true },
    ) {
        val uid = store.uid
        val locked = store.lockedCategoryIds()
        val active = if (NotificationPreferences.isEnabled(context)) store.sql.rows("""
            SELECT t.id,t.category_id,r.remind_at FROM task_reminders r JOIN tasks t ON t.id=r.task_id
            JOIN categories c ON c.id=t.category_id JOIN category_members m ON m.category_id=c.id AND m.user_uid=r.user_uid
            WHERE r.user_uid=? AND m.status='ACTIVE' AND r.deleted_at IS NULL AND r.is_enabled=1
              AND t.deleted_at IS NULL AND c.deleted_at IS NULL AND t.is_done=0
        """.trimIndent(), uid).filterNot { it.string("category_id") in locked }
            .associate { it.string("id") to it.long("remind_at") } else emptyMap()
        val preferences = prefs(context)
        val tracked = trackedReminders(preferences, uid)
        val placed = registrations.getOrPut(uid) { mutableMapOf() }
        val notificationManager = NotificationManagerCompat.from(context)

        // An elapsed deadline can still have a pending alarm or a visible notification.
        val obsolete = tracked.filter { (id, at) ->
            val currentAt = active[id]
            when {
                currentAt == null -> true
                at == null -> justSaved == (id to currentAt)
                else -> at != currentAt
            }
        }
        for ((id, at) in obsolete) {
            TaskReminderScheduler.cancel(context, id, uid, at)
            notificationManager.cancel(uid, id.hashCode())
            tracked.remove(id)
            placed.remove(id)
        }

        val mode = TaskReminderScheduler.preferredMode(context)
        for ((id, at) in active) {
            val wasTracked = id in tracked
            val desired = Registration(at, mode)
            if (!rebuild && placed[id] == desired) continue
            val scheduledMode = TaskReminderScheduler.schedule(context, id, uid, at, mode, currentTime())
            if (scheduledMode != null) {
                if (wasTracked && tracked[id] == null) {
                    TaskReminderScheduler.cancel(context, id, uid, null)
                    notificationManager.cancel(uid, id.hashCode())
                }
                tracked[id] = at
                placed[id] = Registration(at, scheduledMode)
            } else if (!wasTracked && justSaved == (id to at) && at <= currentTime()) {
                tracked[id] = at
                TaskReminderReceiver.deliver(context, store, id, at, isCurrentAccount)
            }
        }

        if (placed.isEmpty()) registrations.remove(uid)
        val editor = preferences.edit()
        if (tracked.isEmpty()) {
            editor.remove(uid)
        } else {
            val entries = JSONObject()
            tracked.forEach { (id, at) -> entries.put(id, at ?: JSONObject.NULL) }
            editor.putString(uid, entries.toString())
        }
        editor.apply()
    }

    @Synchronized
    fun clearOtherAccounts(context: Context, uid: String) {
        (prefs(context).all.keys - uid).forEach { cancel(context, it) }
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.tag != uid && it.tag != InvitationNotifications.tag(uid) }
            .forEach { manager.cancel(it.tag, it.id) }
        NotificationPreferences.keepAccount(context, uid)
    }

    @Synchronized
    fun cancel(context: Context, uid: String) {
        val preferences = prefs(context)
        trackedReminders(preferences, uid).forEach { (id, at) -> TaskReminderScheduler.cancel(context, id, uid, at) }
        registrations.remove(uid)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.activeNotifications.filter { it.tag == uid }.forEach { manager.cancel(uid, it.id) }
        preferences.edit().remove(uid).apply()
    }
}
