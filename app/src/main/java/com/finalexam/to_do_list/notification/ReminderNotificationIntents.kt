package com.finalexam.to_do_list.notification

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.finalexam.to_do_list.controller.home.HomeActivity

internal data class ReminderTaskTarget(val uid: String, val taskId: String)

internal object ReminderNotificationIntents {
    private const val SCHEME = "todolist"
    private const val OPEN_TASK = "reminder-task"
    private const val COMPLETE_TASK = "reminder-complete"
    private const val ACTION_COMPLETE = "com.finalexam.to_do_list.action.COMPLETE_REMINDER"

    fun openTask(context: Context, uid: String, taskId: String): Intent =
        Intent(context, HomeActivity::class.java).apply {
            action = Intent.ACTION_VIEW
            data = targetUri(OPEN_TASK, uid, taskId)
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }

    fun completeTask(context: Context, uid: String, taskId: String): Intent =
        Intent(context, ReminderCompletionReceiver::class.java).apply {
            action = ACTION_COMPLETE
            data = targetUri(COMPLETE_TASK, uid, taskId)
        }

    fun taskTarget(intent: Intent): ReminderTaskTarget? =
        target(intent, Intent.ACTION_VIEW, OPEN_TASK)

    fun completionTarget(intent: Intent): ReminderTaskTarget? =
        target(intent, ACTION_COMPLETE, COMPLETE_TASK)

    private fun targetUri(authority: String, uid: String, taskId: String): Uri =
        Uri.Builder().scheme(SCHEME).authority(authority).appendPath(uid).appendPath(taskId).build()

    private fun target(intent: Intent, action: String, authority: String): ReminderTaskTarget? {
        val data = intent.data ?: return null
        if (intent.action != action || data.scheme != SCHEME || data.authority != authority) return null
        val paths = data.pathSegments
        if (paths.size != 2 || paths.any(String::isBlank)) return null
        return ReminderTaskTarget(paths[0], paths[1])
    }
}
