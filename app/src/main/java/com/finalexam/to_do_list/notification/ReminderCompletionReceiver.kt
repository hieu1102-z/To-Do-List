package com.finalexam.to_do_list.notification

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.app.NotificationManagerCompat
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.UnifiedTaskRepository
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException

class ReminderCompletionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val target = ReminderNotificationIntents.completionTarget(intent) ?: return
        val app = context.applicationContext
        val pending = goAsync()
        try {
            io.execute { complete(app, target, pending) }
        } catch (error: RejectedExecutionException) {
            logFailure(error)
            pending.finish()
        }
    }

    private fun complete(context: Context, target: ReminderTaskTarget, pending: PendingResult) {
        try {
            if (AccountSession.restore(context)?.uid != target.uid) {
                Log.d(TAG, "Ignored reminder action for an inactive account")
                pending.finish()
                return
            }
            UnifiedTaskRepository.get(context).completeFromReminder(target.uid, target.taskId) { result ->
                try {
                    result.fold({
                        NotificationManagerCompat.from(context).cancel(target.uid, target.taskId.hashCode())
                    }, ::logFailure)
                } catch (error: RuntimeException) {
                    logFailure(error)
                } finally {
                    pending.finish()
                }
            }
        } catch (error: RuntimeException) {
            logFailure(error)
            pending.finish()
        }
    }

    private fun logFailure(error: Throwable) {
        Log.w(TAG, "Could not complete reminder task (${error.javaClass.simpleName})")
    }

    companion object {
        private const val TAG = "ReminderCompletion"
        private val io = Executors.newSingleThreadExecutor()
    }
}
