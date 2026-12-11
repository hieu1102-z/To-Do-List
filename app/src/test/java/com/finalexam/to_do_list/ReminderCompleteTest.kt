package com.finalexam.to_do_list

import android.app.Application
import com.finalexam.to_do_list.model.repository.AccountWorkspace
import com.finalexam.to_do_list.model.repository.completeReminderTask
import com.finalexam.to_do_list.model.repository.long
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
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
class ReminderCompleteTest : DatabaseTestBase() {
    @Test fun completesOnce() {
        task()
        execute("UPDATE tasks SET revision=7 WHERE id='task'")
        val store = AccountWorkspace(uid, database)

        store.transaction { store.completeReminderTask("task") }
        val completedAt = scalar("SELECT completed_at FROM tasks")
        val changedAt = scalar("SELECT client_updated_at FROM tasks")
        store.transaction { store.completeReminderTask("task") }

        assertNotNull(completedAt)
        assertEquals(completedAt, scalar("SELECT completed_at FROM tasks"))
        assertEquals(changedAt, scalar("SELECT client_updated_at FROM tasks"))
        assertEquals("1", scalar("SELECT is_done FROM tasks"))
        val command = store.envelope(store.commands().single())
        assertEquals("COMPLETE", command["kind"])
        assertEquals("task", command["task_id"])
        assertEquals(7L, command.long("base_revision"))
        assertEquals(1L, ((command["payload"] as Map<*, *>)["is_done"] as Number).toLong())
    }

    @Test fun editorCanComplete() {
        task()
        user("editor")
        execute("UPDATE users SET email_verified=1 WHERE uid='editor'")
        member("editor", role = "EDITOR")
        val store = AccountWorkspace("editor", database)

        store.transaction { store.completeReminderTask("task") }

        assertEquals("1", scalar("SELECT is_done FROM tasks"))
        assertEquals("editor", store.commands().single()["actor_uid"])
    }

    @Test fun deniesReadOnly() {
        task()
        user("viewer")
        execute("UPDATE users SET email_verified=1 WHERE uid='viewer'")
        member("viewer", role = "VIEWER")
        val viewer = AccountWorkspace("viewer", database)
        val outsider = AccountWorkspace("outsider", database)

        assertThrows(IllegalStateException::class.java) { viewer.transaction { viewer.completeReminderTask("task") } }
        assertThrows(IllegalStateException::class.java) { outsider.transaction { outsider.completeReminderTask("task") } }

        assertEquals("0", scalar("SELECT is_done FROM tasks"))
        assertEquals(0, count("sync_queue"))
    }

    @Test fun deniesDeleted() {
        task()
        task("category-trashed", study)
        execute("UPDATE tasks SET deleted_at=50 WHERE id='task'")
        execute("UPDATE categories SET deleted_at=50 WHERE id=?", study)
        val store = AccountWorkspace(uid, database)

        for (id in listOf("task", "category-trashed", "missing")) {
            assertThrows(IllegalStateException::class.java) { store.transaction { store.completeReminderTask(id) } }
        }

        assertEquals("0", scalar("SELECT SUM(is_done) FROM tasks"))
        assertTrue(store.commands().isEmpty())
    }
}
