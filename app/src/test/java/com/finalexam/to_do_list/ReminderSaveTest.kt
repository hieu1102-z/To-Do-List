package com.finalexam.to_do_list

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.finalexam.to_do_list.model.local.AppDatabase
import com.finalexam.to_do_list.model.local.entity.UserEntity
import com.finalexam.to_do_list.model.repository.AccountWorkspace
import com.finalexam.to_do_list.model.repository.ReminderTimeElapsed
import com.finalexam.to_do_list.model.repository.long
import com.finalexam.to_do_list.model.repository.rows
import com.finalexam.to_do_list.model.repository.taskFields
import com.finalexam.to_do_list.model.repository.uuid
import com.finalexam.to_do_list.model.repository.writeTaskReminder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.SQLiteMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class, manifest = Config.NONE)
@SQLiteMode(SQLiteMode.Mode.NATIVE)
class ReminderSaveTest {
    @Test fun submittedBefore() = withTask { categoryId, taskId ->
        val remindAt = System.currentTimeMillis() - 1
        val submittedAt = remindAt - 1

        val saved = transaction { writeTaskReminder(categoryId, taskId, remindAt, submittedAt) }

        assertEquals(taskId to remindAt, saved)
        assertEquals(remindAt, sql.rows("SELECT remind_at FROM task_reminders").single().long("remind_at"))
        val payload = envelope(commands().last())["payload"] as Map<*, *>
        assertEquals(remindAt, (payload["remind_at"] as Number).toLong())
        assertNull(transaction { writeTaskReminder(categoryId, taskId, remindAt, submittedAt) })
    }

    @Test fun submittedTooLate() = withTask { categoryId, taskId ->
        val remindAt = System.currentTimeMillis() - 1
        for (submittedAt in listOf(remindAt, remindAt + 1)) {
            assertThrows(ReminderTimeElapsed::class.java) {
                transaction {
                    sql.execSQL("UPDATE tasks SET title='Edited' WHERE id=?", arrayOf(taskId))
                    writeTaskReminder(categoryId, taskId, remindAt, submittedAt)
                }
            }
        }

        assertEquals("Task", sql.rows("SELECT title FROM tasks").single()["title"])
        assertTrue(sql.rows("SELECT task_id FROM task_reminders").isEmpty())
        assertTrue(commands().none { it["entity_type"] == "REMINDER" })
    }

    private fun withTask(test: AccountWorkspace.(String, String) -> Unit) {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val uid = uuid()
        try {
            AccountWorkspace(uid, AppDatabase.accountBuilder(context, uid).allowMainThreadQueries().build()).use { store ->
                store.database.users().upsert(UserEntity(uid, "a@example.test", "a@example.test", "A"))
                val categoryId = store.transaction { store.createCategory("Study") }
                val taskId = uuid()
                store.upsert("tasks", taskFields("Task", "", 2, null, "NONE") + mapOf(
                    "id" to taskId, "category_id" to categoryId, "created_by_uid" to uid,
                    "created_at" to 1, "client_updated_at" to 1
                ))
                store.test(categoryId, taskId)
            }
        } finally {
            context.deleteDatabase(AppDatabase.accountFileName(uid))
        }
    }
}
