package com.saif.hisab.data

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Local (Room) copy of a transaction. This is the single source of truth for
 * the UI — the app works fully offline; the server is only a backup reached
 * through sync.
 */
@Entity(
    tableName = "transactions",
    indices = [Index(value = ["uuid"], unique = true)]
)
data class TransactionEntity(
    @PrimaryKey(autoGenerate = true)
    val localId: Long = 0,
    /** Client-generated UUID; the identity used for sync/merge. */
    val uuid: String,
    /** Server-side id once the row exists in the cloud, null before first sync. */
    val serverId: Long? = null,
    val type: String, // "income" | "expense"
    val amount: Double,
    val category: String,
    val note: String? = null,
    val date: String, // YYYY-MM-DD
    /** Soft delete: kept locally (hidden) until the deletion has been uploaded. */
    val deleted: Boolean = false,
    /** True when this row still needs to be uploaded to the server. */
    val dirty: Boolean = true,
    /** Server's updated_at stamp from the last sync that touched this row. */
    val serverUpdatedAt: String? = null
)
