package com.finalexam.to_do_list

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.finalexam.to_do_list.model.local.AppDatabase
import com.finalexam.to_do_list.model.repository.AccountProfileStore
import com.finalexam.to_do_list.model.repository.AccountSession
import com.finalexam.to_do_list.model.repository.AccountSessions
import com.finalexam.to_do_list.model.repository.AccountWorkspace
import com.finalexam.to_do_list.model.repository.AuthRepository
import com.finalexam.to_do_list.model.repository.UnifiedTaskRepository
import com.finalexam.to_do_list.model.repository.defaultCategoryId
import com.finalexam.to_do_list.model.repository.taskFields
import com.finalexam.to_do_list.model.repository.uuid
import com.finalexam.to_do_list.model.remote.AuthUser
import java.io.Closeable
import java.util.concurrent.Callable
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit.SECONDS
import org.robolectric.util.ReflectionHelpers

/** Installs cached credentials without Firebase and keeps the production Room and Activity paths. */
internal class NotificationJvmAccount(emailVerified: Boolean = true) : Closeable {
    val context: Application = ApplicationProvider.getApplicationContext()
    val uid = uuid()
    private val worker = Executors.newSingleThreadExecutor()
    private val coordinator = ReflectionHelpers.getStaticField<AccountSessions>(AccountSession::class.java, "coordinator")
    private val previousSession = ReflectionHelpers.getField<AccountSession?>(coordinator, "session")
    private val previousAuth = ReflectionHelpers.getStaticField<AuthRepository?>(AuthRepository::class.java, "instance")
    private val previousTasks = ReflectionHelpers.getStaticField<UnifiedTaskRepository?>(UnifiedTaskRepository::class.java, "instance")
    private val gateway = RegistrationGateway().apply {
        currentUser = AuthUser(uid, "$uid@example.test", "Test user", emailVerified)
    }
    private val tasks: UnifiedTaskRepository
    private val taskWorker: ExecutorService

    init {
        val auth = AuthRepository(gateway, AccountProfileStore {}, Executor { it.run() }, { it() })
        ReflectionHelpers.setStaticField(AuthRepository::class.java, "instance", auth)
        ReflectionHelpers.setStaticField(UnifiedTaskRepository::class.java, "instance", null)
        tasks = UnifiedTaskRepository.get(context)
        taskWorker = ReflectionHelpers.getField(tasks, "executor")
        try {
            disk { check(AccountSession.prepare(context, uid, false) == null) }
        } catch (error: Throwable) {
            close()
            throw error
        }
    }

    fun seedTask(title: String): String = access {
        val taskId = uuid()
        transaction {
            upsert("tasks", taskFields(title, "", 2, null, "NONE") + mapOf(
                "id" to taskId, "category_id" to defaultCategoryId(uid), "created_by_uid" to uid,
                "created_at" to 10, "client_updated_at" to 10
            ))
        }
        taskId
    }

    fun <T> access(read: AccountWorkspace.() -> T): T = disk {
        AccountSession.access(context, checkNotNull(AccountSession.current(context)), read)
    }

    fun coldStart() {
        awaitRepositoryIdle()
        ReflectionHelpers.setField(coordinator, "session", null)
    }

    fun loseEmailVerification() {
        gateway.currentUser = requireNotNull(gateway.currentUser).copy(emailVerified = false)
    }

    fun awaitRepositoryIdle() {
        taskWorker.submit {}.get(10, SECONDS)
    }

    private fun <T> disk(work: () -> T): T = worker.submit(Callable(work)).get(30, SECONDS)

    override fun close() {
        try {
            awaitRepositoryIdle()
            disk { AccountSession.revoke(context, uid) }
        } finally {
            worker.shutdownNow()
            taskWorker.shutdownNow()
            ReflectionHelpers.getField<ExecutorService>(tasks, "remoteExecutor").shutdownNow()
            ReflectionHelpers.setStaticField(UnifiedTaskRepository::class.java, "instance", previousTasks)
            ReflectionHelpers.setStaticField(AuthRepository::class.java, "instance", previousAuth)
            ReflectionHelpers.setField(coordinator, "session", previousSession)
            context.deleteDatabase(AppDatabase.accountFileName(uid))
        }
    }
}
