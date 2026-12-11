package com.finalexam.to_do_list.model.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** A server-reported lock may exist before the category has been downloaded. */
@Entity(tableName = "workspace_category_locks")
internal data class WorkspaceCategoryLockEntity(
    @PrimaryKey @ColumnInfo(name = "category_id") val categoryId: String
)
