package com.finalexam.to_do_list

import android.app.Application
import android.os.Looper
import com.finalexam.to_do_list.model.local.entity.UserEntity
import com.finalexam.to_do_list.model.repository.UnifiedTaskRepository
import com.finalexam.to_do_list.model.repository.taskFields
import com.finalexam.to_do_list.model.repository.uuid
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class TaskParticipationRepositoryTest {
    @Test fun setsExplicitState() = NotificationJvmAccount().use { account ->
        val peer = uuid()
        val taskId = uuid()
        val task = account.access {
            val categoryId = createCategory("Dự án")
            database.users().upsert(UserEntity(peer, "peer@example.test", "peer@example.test", "Test user"))
            upsert("category_members", mapOf(
                "category_id" to categoryId, "user_uid" to peer, "role" to "EDITOR", "joined_at" to 1L
            ))
            upsert("tasks", taskFields("Công việc chung", "", 2, null, "NONE") + mapOf(
                "id" to taskId, "category_id" to categoryId, "created_by_uid" to uid,
                "created_at" to 1L, "client_updated_at" to 1L
            ))
            upsert("task_participants", mapOf(
                "task_id" to taskId, "category_id" to categoryId, "user_uid" to peer, "joined_at" to 1L
            ))
            home().single()
        }
        assertEquals("Test user", task.participantNames)
        assertFalse(task.isCurrentUserParticipant)

        val repository = UnifiedTaskRepository.get(account.context)
        fun setParticipating(participating: Boolean) {
            var result: Result<Unit>? = null
            repository.setParticipating(task, participating) { result = it }
            account.awaitRepositoryIdle()
            shadowOf(Looper.getMainLooper()).idle()
            checkNotNull(result).getOrThrow()
        }

        setParticipating(false)
        setParticipating(true)
        setParticipating(true)
        account.access {
            assertTrue(home().single().isCurrentUserParticipant)
            assertEquals(listOf("CREATE"), commands().filter { it["entity_type"] == "PARTICIPANT" }
                .map { envelope(it)["kind"] })
        }

        setParticipating(false)
        setParticipating(false)
        account.access {
            assertFalse(home().single().isCurrentUserParticipant)
            assertTrue(database.tasks().homeTasks(peer).single().isCurrentUserParticipant)
            assertEquals(listOf("CREATE", "WITHDRAW"), commands().filter { it["entity_type"] == "PARTICIPANT" }
                .map { envelope(it)["kind"] })
        }
    }
}
