package com.saif.hisab.data

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * A monthly recurring-transaction rule (local only, like categories and the
 * budget — the transactions it generates are ordinary rows that sync as
 * usual). [dayOfMonth] is capped at 28 so the rule can fire in every month.
 * [lastRunMonth] is the "YYYY-MM" the rule last generated a transaction for,
 * which makes generation idempotent across app starts.
 */
@Entity(tableName = "recurring")
data class RecurringEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val type: String, // "income" | "expense"
    val amount: Double,
    val category: String,
    val note: String? = null,
    val dayOfMonth: Int,
    val active: Boolean = true,
    val lastRunMonth: String? = null
)
