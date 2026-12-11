package com.finalexam.to_do_list.controller.home

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.finalexam.to_do_list.R
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.AuthRepository
import com.finalexam.to_do_list.model.repository.Row
import com.finalexam.to_do_list.model.repository.UnifiedTaskRepository
import com.finalexam.to_do_list.model.repository.WorkspaceSync
import com.finalexam.to_do_list.model.repository.businessCode
import com.finalexam.to_do_list.model.repository.long
import com.finalexam.to_do_list.model.repository.pendingInboxExpiries
import com.finalexam.to_do_list.model.repository.string
import com.finalexam.to_do_list.model.repository.uuid
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

internal class WorkspaceInvitations internal constructor(
    private val application: Application,
    private val source: Source
) : AndroidViewModel(application) {
    constructor(application: Application) : this(application, RemoteSource(application))

    internal interface Source {
        fun refreshes(session: AccountSession): Flow<Long>
        fun fetch(callback: (Result<List<Row>>) -> Unit)
        fun send(request: Row, callback: (Result<Row>) -> Unit)
        fun resolved(session: AccountSession, id: String)
    }

    private class RemoteSource(private val application: Application) : Source {
        private val repository get() = UnifiedTaskRepository.get(application)

        override fun refreshes(session: AccountSession) = WorkspaceSync.invitationRefreshes(application, session)

        override fun fetch(callback: (Result<List<Row>>) -> Unit) =
            repository.onlineSharing(callback, scheduleSync = false) { it.pages("INBOX") }

        override fun send(request: Row, callback: (Result<Row>) -> Unit) =
            repository.onlineSharing(callback) { it.call(request) }

        override fun resolved(session: AccountSession, id: String) =
            WorkspaceSync.invitationResolved(application, session, id)
    }

    data class Card(
        val id: String,
        val category: String,
        val inviter: String,
        val role: String,
        val expiresAt: Long,
        val busy: Boolean,
        val error: String?
    )

    data class State(
        val cards: List<Card> = emptyList(),
        val loading: Boolean = true,
        val error: String? = null,
        val message: String? = null,
        val verificationRequired: Boolean = false
    )

    private class Inbox(val session: AccountSession) {
        val state = MutableStateFlow(State())
        val refresh = MutableStateFlow(0L)
        val busy = mutableSetOf<String>()
        val resolved = mutableSetOf<String>()
        val actionErrors = mutableMapOf<String, String>()
        var rows = emptyList<Row>()
        var observers = 0
        var updates: Job? = null
        var expiry: Job? = null

        fun stopWatching() {
            updates?.cancel()
            updates = null
            expiry?.cancel()
            expiry = null
        }
    }

    private val verified get() = AuthRepository.get(application).user?.emailVerified == true
    private var inbox: Inbox? = null

    /** Collect only while the invitation page is visible. Writes can outlive a collector. */
    fun state(session: AccountSession): Flow<State> = flow {
        if (!isCurrent(session)) return@flow
        val page = inbox?.takeIf { it.session === session } ?: Inbox(session).also {
            inbox?.stopWatching()
            inbox = it
        }
        page.observers++
        if (page.observers == 1) watch(page)
        try {
            page.state.collect { if (isCurrent(session)) emit(it) }
        } finally {
            page.observers--
            if (page.observers == 0) page.stopWatching()
        }
    }

    fun retry(session: AccountSession) {
        val page = inbox?.takeIf { it.session === session && isCurrent(session) } ?: return
        page.state.value = page.state.value.copy(loading = page.state.value.cards.isEmpty(), error = null)
        page.refresh.value++
    }

    fun respond(session: AccountSession, invitationId: String, accept: Boolean) {
        val page = inbox?.takeIf { it.session === session && isCurrent(session) && it.observers > 0 } ?: return
        if (!verified) {
            requireVerification(page)
            return
        }
        val now = System.currentTimeMillis()
        val row = pendingInvitationRows(page.rows, page.resolved, now).firstOrNull { it["id"] == invitationId }
        if (row == null) {
            publish(page)
            return
        }
        if (!page.busy.add(invitationId)) return
        page.actionErrors.remove(invitationId)
        publish(page, page.state.value.copy(message = null))

        val request = invitationResponse(row, accept, now)
        source.send(request) { result ->
            page.busy.remove(invitationId)
            if (!isCurrent(session)) return@send
            val code = result.exceptionOrNull()?.businessCode()
            val feedback = when {
                result.isSuccess -> {
                    resolve(page, invitationId)
                    if (accept) R.string.invitation_accepted else R.string.invitation_declined
                }
                code == "EMAIL_NOT_VERIFIED" || !verified -> {
                    requireVerification(page)
                    return@send
                }
                code in terminalErrors -> {
                    resolve(page, invitationId)
                    errorMessage(code)
                }
                else -> {
                    page.actionErrors[invitationId] = application.getString(errorMessage(code))
                    if (code == "REVISION_CONFLICT" || code == "CATEGORY_TRASHED") page.refresh.value++
                    null
                }
            }
            publish(page, page.state.value.copy(message = feedback?.let(application::getString)))
        }
    }

    private fun watch(page: Inbox) {
        if (!verified) requireVerification(page)
        else publish(page, if (page.state.value.verificationRequired) State() else page.state.value)
        page.updates = viewModelScope.launch {
            source.refreshes(page.session)
                .combine(page.refresh) { _, _ -> Unit }
                .conflate()
                .collect {
                    if (!isCurrent(page.session)) return@collect
                    val result = suspendCancellableCoroutine<Result<List<Row>>> { continuation ->
                        source.fetch { continuation.resume(it) }
                    }
                    if (isCurrent(page.session)) loaded(page, result)
                }
        }
    }

    private fun loaded(page: Inbox, result: Result<List<Row>>) {
        val code = result.exceptionOrNull()?.businessCode()
        if (!verified || code == "EMAIL_NOT_VERIFIED") {
            requireVerification(page)
            return
        }
        result.onSuccess { rows ->
            page.rows = rows
            // A refresh already in progress may still contain a just-resolved invitation.
            val pending = pendingInboxExpiries(rows, System.currentTimeMillis()).keys
            page.resolved.retainAll(pending)
            page.actionErrors.keys.retainAll(pending)
        }
        publish(page, page.state.value.copy(
            loading = false,
            error = if (result.isFailure) application.getString(errorMessage(code)) else null,
            verificationRequired = false
        ))
    }

    private fun resolve(page: Inbox, id: String) {
        page.resolved.add(id)
        page.actionErrors.remove(id)
        source.resolved(page.session, id)
        page.refresh.value++
    }

    private fun requireVerification(page: Inbox) {
        page.rows = emptyList()
        page.actionErrors.clear()
        page.expiry?.cancel()
        page.expiry = null
        page.state.value = State(loading = false, verificationRequired = true)
    }

    private fun publish(page: Inbox, state: State = page.state.value) {
        val now = System.currentTimeMillis()
        val cards = pendingInvitationRows(page.rows, page.resolved, now).map { row ->
            val id = row.string("id")
            Card(
                id,
                row.label("category_name", R.string.invitation_unknown_category),
                row.label("inviter_name", R.string.invitation_unknown_sender),
                application.getString(when (row["offered_role"]) {
                    "EDITOR" -> R.string.invitation_role_editor
                    else -> R.string.invitation_role_viewer
                }),
                row.long("expires_at"),
                id in page.busy,
                page.actionErrors[id]
            )
        }
        page.state.value = state.copy(cards = cards)
        page.expiry?.cancel()
        val nextExpiry = cards.minOfOrNull { it.expiresAt }
        page.expiry = if (page.observers > 0 && nextExpiry != null) viewModelScope.launch {
            delay(nextExpiry - now)
            page.expiry = null
            if (isCurrent(page.session)) publish(page)
        } else null
    }

    private fun Row.label(key: String, fallback: Int) =
        (get(key) as? String)?.takeIf { it.isNotBlank() } ?: application.getString(fallback)

    private fun isCurrent(session: AccountSession) = AccountSession.current(application) === session

    private fun errorMessage(code: String?) = when (code) {
        "BACKEND_NOT_CONFIGURED" -> R.string.invitation_backend_unavailable
        "NETWORK", "UNAVAILABLE", "DEADLINE_EXCEEDED" -> R.string.invitation_connection_failed
        "REVISION_CONFLICT" -> R.string.invitation_changed
        "INVITATION_EXPIRED" -> R.string.invitation_expired
        "INVITATION_NOT_PENDING" -> R.string.invitation_already_answered
        "PERMISSION_DENIED", "INVITATION_EMAIL_MISMATCH" -> R.string.invitation_permission_denied
        "NOT_FOUND", "CATEGORY_TRASHED" -> R.string.invitation_category_unavailable
        "CATEGORY_BUSY" -> R.string.invitation_category_busy
        else -> R.string.invitation_request_failed
    }

    private companion object {
        val terminalErrors = setOf("INVITATION_EXPIRED", "INVITATION_NOT_PENDING", "NOT_FOUND")
    }
}

internal fun pendingInvitationRows(rows: List<Row>, resolved: Set<String>, now: Long): List<Row> {
    val pending = pendingInboxExpiries(rows, now)
    return rows.filter { row ->
        val id = row["id"] as? String
        id != null && id in pending && id !in resolved
    }
        .sortedByDescending { it.long("created_at") }
}

internal fun invitationResponse(row: Row, accept: Boolean, now: Long): Row = mapOf(
    "kind" to if (accept) "ACCEPT" else "DECLINE",
    "invitation_id" to row["id"],
    "category_id" to row["category_id"],
    "base_revision" to row["revision"],
    "operation_id" to uuid(),
    "client_occurred_at" to now
)
