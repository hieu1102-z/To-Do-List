package com.finalexam.to_do_list

import com.finalexam.to_do_list.controller.home.SyncIssueCard
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncIssueCardTest {
    @Test fun issueWaitingForDefaultCategoryHasNoManualResolution() {
        val issue = SyncIssueCard("Thay đổi danh mục", "Không có danh mục", "Chờ đồng bộ",
            mapOf("default_category_pending" to true))

        assertFalse(issue.canResolve)
    }

    @Test fun discardedDraftCanResolveAnIssueWithoutReapplicableFields() {
        val issue = SyncIssueCard("Nộp bài", "Công việc", "Công việc này không còn trên máy chủ.",
            mapOf("default_category_pending" to false, "reapply_fields" to emptySet<String>()))

        assertTrue(issue.canResolve)
    }
}
