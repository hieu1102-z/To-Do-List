package com.finalexam.to_do_list.notification

import android.content.Context
import com.finalexam.to_do_list.model.local.relation.HomeTask

object NotificationPreferences {

    private const val PREF_NAME = "notification_settings"
    private const val KEY_ENABLED = "notifications_enabled"
    private const val KEY_LEGACY_UNREAD = "notification_unread"
    private const val KEY_DISMISSED_REMINDERS = "dismissed_reminders"
    private const val SEEN_REMINDER_PREFIX = "seen_reminder/"

    private fun preferences(context: Context) = context.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

    private fun seenReminderPrefix(uid: String) = "$SEEN_REMINDER_PREFIX${uid.length}:$uid/"

    fun isEnabled(context: Context): Boolean {
        return preferences(context).getBoolean(KEY_ENABLED, true)
    }

    fun setEnabled(context: Context, enabled: Boolean) {
        preferences(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    internal fun unseenReminderCount(context: Context, uid: String, reminders: List<HomeTask>): Int {
        val preferences = preferences(context)
        val prefix = seenReminderPrefix(uid)
        return reminders.count { task ->
            val dueAt = task.dueAt
            val key = prefix + task.id
            task.workspaceUid == uid && dueAt != null &&
                (!preferences.contains(key) || preferences.getLong(key, 0L) != dueAt)
        }
    }

    @Synchronized
    internal fun markRemindersSeen(context: Context, uid: String, reminders: List<HomeTask>) {
        val prefix = seenReminderPrefix(uid)
        val preferences = preferences(context)
        val editor = preferences.edit()
        for (task in reminders) {
            val dueAt = task.dueAt ?: continue
            if (task.workspaceUid == uid) editor.putLong(prefix + task.id, dueAt)
        }
        editor.apply()
    }

    @Synchronized
    internal fun keepAccount(context: Context, uid: String) {
        val preferences = preferences(context)
        val dismissed = dismissedReminders(context).filter { it.startsWith("$uid/") }.toSet()
        val editor = preferences.edit().remove(KEY_LEGACY_UNREAD).putStringSet(KEY_DISMISSED_REMINDERS, dismissed)
        val prefix = seenReminderPrefix(uid)
        preferences.all.keys.filter { it.startsWith(SEEN_REMINDER_PREFIX) && !it.startsWith(prefix) }
            .forEach { editor.remove(it) }
        check(editor.commit())
    }

    fun dismissedReminders(context: Context): Set<String> =
        preferences(context).getStringSet(KEY_DISMISSED_REMINDERS, emptySet())?.toSet() ?: emptySet()

    @Synchronized
    fun dismissReminders(context: Context, taskIds: Set<String>) {
        if (taskIds.isEmpty()) return
        val dismissed = dismissedReminders(context) + taskIds
        preferences(context).edit().putStringSet(KEY_DISMISSED_REMINDERS, dismissed).apply()
    }
}
