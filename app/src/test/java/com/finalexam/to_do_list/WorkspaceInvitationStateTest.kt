package com.finalexam.to_do_list

import android.app.Application
import android.os.Looper
import com.finalexam.to_do_list.controller.home.WorkspaceInvitations
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.Row
import com.finalexam.to_do_list.model.repository.WorkspaceRequestError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@LooperMode(LooperMode.Mode.PAUSED)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class WorkspaceInvitationStateTest {
    @Test fun retryAndLiveUpdate() = withInbox {
        observe()
        assertTrue(state.loading)
        source.completeFetch(Result.failure(WorkspaceRequestError("NETWORK")))
        assertFalse(state.loading)
        assertEquals(context.getString(R.string.invitation_connection_failed), state.error)

        model.retry(session)
        idle()
        assertTrue(state.loading)
        source.completeFetch(Result.success(listOf(invite("first", 1))))
        assertEquals(listOf("first"), cardIds)
        assertNull(state.error)

        source.signals.value++
        idle()
        source.completeFetch(Result.success(listOf(invite("first", 1), invite("new", 2))))
        assertEquals(listOf("new", "first"), cardIds)
    }

    @Test fun respondAndReopen() = withInbox {
        val rows = listOf(invite("first", 1), invite("second", 2))
        val firstObserver = observe()
        source.completeFetch(Result.success(rows))

        model.respond(session, "first", accept = true)
        idle()
        assertTrue(card("first").busy)
        assertEquals(listOf("ACCEPT"), source.commands)

        firstObserver.cancel()
        idle()
        assertEquals(0, source.signals.subscriptionCount.value)
        val nextObserver = observe()
        assertTrue(card("first").busy)
        source.completeFetch(Result.success(rows))
        model.respond(session, "first", accept = false)
        assertEquals(listOf("ACCEPT"), source.commands)

        source.completeSend(Result.failure(WorkspaceRequestError("NETWORK")))
        assertFalse(card("first").busy)
        assertEquals(context.getString(R.string.invitation_connection_failed), card("first").error)

        model.respond(session, "first", accept = true)
        idle()
        assertNull(card("first").error)
        source.completeSend(Result.success(emptyMap()))
        assertEquals(listOf("second"), cardIds)
        assertEquals(listOf("first"), source.resolved)
        source.completeFetch(Result.success(rows))
        assertEquals(listOf("second"), cardIds)

        model.respond(session, "second", accept = false)
        nextObserver.cancel()
        idle()
        source.completeSend(Result.success(emptyMap()))
        assertEquals(listOf("ACCEPT", "ACCEPT", "DECLINE"), source.commands)
        assertEquals(listOf("first", "second"), source.resolved)
        observe()
        assertEquals(emptyList<String>(), cardIds)
        source.completeFetch(Result.success(emptyList()))
        assertFalse(state.loading)
    }

    private fun withInbox(test: TestInbox.() -> Unit) = NotificationJvmAccount().use { account ->
        val inbox = TestInbox(account.context)
        try {
            inbox.test()
        } finally {
            inbox.scope.cancel()
            inbox.idle()
        }
    }

    private class TestInbox(val context: Application) {
        private val main = shadowOf(Looper.getMainLooper())
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
        val session = requireNotNull(AccountSession.current(context))
        val source = FakeSource(::idle)
        val model = WorkspaceInvitations(context, source)
        lateinit var state: WorkspaceInvitations.State
        val cardIds get() = state.cards.map { it.id }

        fun idle() = main.idle()

        fun observe() = scope.launch { model.state(session).collect { state = it } }.also { idle() }

        fun card(id: String) = state.cards.single { it.id == id }

        fun invite(id: String, createdAt: Long): Row = mapOf(
            "id" to id,
            "created_at" to createdAt,
            "expires_at" to System.currentTimeMillis() + 60_000L,
            "status" to "PENDING"
        )
    }

    private class FakeSource(private val idle: () -> Unit) : WorkspaceInvitations.Source {
        val signals = MutableStateFlow(0L)
        val commands = mutableListOf<String>()
        val resolved = mutableListOf<String>()
        private val fetches = ArrayDeque<(Result<List<Row>>) -> Unit>()
        private val sends = ArrayDeque<(Result<Row>) -> Unit>()

        override fun refreshes(session: AccountSession) = signals

        override fun fetch(callback: (Result<List<Row>>) -> Unit) {
            fetches.addLast(callback)
        }

        override fun send(request: Row, callback: (Result<Row>) -> Unit) {
            commands += request["kind"] as String
            sends.addLast(callback)
        }

        override fun resolved(session: AccountSession, id: String) {
            resolved += id
        }

        fun completeFetch(result: Result<List<Row>>) {
            fetches.removeFirst()(result)
            idle()
        }

        fun completeSend(result: Result<Row>) {
            sends.removeFirst()(result)
            idle()
        }
    }
}
