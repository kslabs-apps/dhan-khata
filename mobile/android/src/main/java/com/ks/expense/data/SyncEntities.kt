package com.ks.expense.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/** The permanent id of one record ([com.ks.expense.core.SyncSchema]): [kind] is its table, [localId] its key there. */
@Entity(tableName = "sync_ids", primaryKeys = ["kind", "local_id"], indices = [Index(value = ["sync_id"], unique = true)])
data class SyncIdEntity(
    val kind: String,
    @ColumnInfo(name = "local_id") val localId: String,
    @ColumnInfo(name = "sync_id") val syncId: String,
)

/** A change that was applied from another device; its [opId] is taken once. Nothing writes this until there is a sync. */
@Entity(tableName = "sync_ops")
data class SyncOpEntity(
    @PrimaryKey @ColumnInfo(name = "op_id") val opId: String,
    @ColumnInfo(name = "sync_id") val syncId: String,
    val action: String,
    @ColumnInfo(name = "at_ms") val atMs: Long,
)
