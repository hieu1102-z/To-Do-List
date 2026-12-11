package com.finalexam.to_do_list.notification

import android.content.Context
import android.content.Intent
import android.net.Uri
import com.finalexam.to_do_list.controller.home.HomeActivity

internal object InvitationNotificationIntent {
    private const val SCHEME = "todolist"
    private const val AUTHORITY = "invitation-inbox"

    fun openInbox(context: Context, uid: String): Intent =
        Intent(Intent.ACTION_VIEW, Uri.Builder().scheme(SCHEME).authority(AUTHORITY).appendPath(uid).build())
            .setClass(context, HomeActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)

    fun targetUid(intent: Intent): String? {
        val data = intent.data ?: return null
        if (intent.action != Intent.ACTION_VIEW || data.scheme != SCHEME || data.authority != AUTHORITY) return null
        return data.pathSegments.singleOrNull()?.takeIf(String::isNotBlank)
    }
}
