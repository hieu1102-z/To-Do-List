package com.finalexam.to_do_list

import com.finalexam.to_do_list.controller.home.invitationResponse
import com.finalexam.to_do_list.controller.home.pendingInvitationRows
import com.finalexam.to_do_list.model.repository.Row
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Test

class WorkspaceInvitationsTest {
    @Test fun pendingInvitationsAppearNewestFirstAndExpireAtTheirDeadline() {
        val rows = listOf(
            invite("older", createdAt = 10, expiresAt = 40),
            invite("newer", createdAt = 20, expiresAt = 30),
            invite("accepted", status = "ACCEPTED"),
            invite("rejected", status = "REJECTED"),
            invite("cancelled", status = "CANCELLED"),
            invite("expired", status = "EXPIRED"),
            invite("local-expiry", expiresAt = 25)
        )

        assertEquals(listOf("newer", "older"), pendingInvitationRows(rows, emptySet(), 25).map { it["id"] })
        assertEquals(listOf("older"), pendingInvitationRows(rows, emptySet(), 30).map { it["id"] })
        assertEquals(emptyList<Row>(), pendingInvitationRows(rows, emptySet(), 40))
    }

    @Test fun staleRefreshDoesNotReshowAnInvitationThatWasJustAnswered() {
        val rows = listOf(invite("answered"), invite("new"))

        assertEquals(listOf("new"), pendingInvitationRows(rows, setOf("answered"), 15).map { it["id"] })
    }

    @Test fun eachResponseSendsTheInvitationCategoryAndLatestRevision() {
        val row = invite("invite-one") + mapOf("category_id" to "category-one", "revision" to 6L)
        val accepted = invitationResponse(row, accept = true, now = 15L)
        val declined = invitationResponse(row, accept = false, now = 16L)

        assertEquals("ACCEPT", accepted["kind"])
        assertEquals("DECLINE", declined["kind"])
        for (request in listOf(accepted, declined)) {
            assertEquals("invite-one", request["invitation_id"])
            assertEquals("category-one", request["category_id"])
            assertEquals(6L, request["base_revision"])
        }
        assertEquals(15L, accepted["client_occurred_at"])
        assertEquals(16L, declined["client_occurred_at"])
        assertNotEquals(accepted["operation_id"], declined["operation_id"])
    }

    private fun invite(
        id: String,
        status: String = "PENDING",
        createdAt: Long = 12L,
        expiresAt: Long = 40L
    ): Row = mapOf("id" to id, "status" to status, "created_at" to createdAt, "expires_at" to expiresAt)
}
