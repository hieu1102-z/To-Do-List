package com.finalexam.to_do_list.controller.home

import com.finalexam.to_do_list.model.local.relation.HomeTask
import java.time.Instant
import java.time.ZoneId

internal fun HomeTask.reminderKey(): String = "$workspaceUid/$id"

internal fun eligibleReminders(
    tasks: List<HomeTask>, dismissed: Set<String>, now: Long, zone: ZoneId
): List<HomeTask> {
    val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
    val startOfEighthDay = today.plusDays(8).atStartOfDay(zone).toInstant().toEpochMilli()
    return tasks.filter { task ->
        val dueAt = task.dueAt
        dueAt != null && !task.done && dueAt < startOfEighthDay && task.reminderKey() !in dismissed
    }
}
