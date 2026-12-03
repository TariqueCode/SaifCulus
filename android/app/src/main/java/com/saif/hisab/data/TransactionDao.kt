package com.saif.hisab.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Row type for the per-category aggregate query. */
data class CategoryTotalRow(
    val category: String,
    val type: String,
    val total: Double
)

@Dao
interface TransactionDao {

    // ---------- UI observation (deleted rows are always hidden) ----------

    @Query(
        "SELECT * FROM transactions WHERE deleted = 0 AND date >= :start AND date < :end " +
            "ORDER BY date DESC, localId DESC"
    )
    fun observeMonthTransactions(start: String, end: String): Flow<List<TransactionEntity>>

    @Query(
        "SELECT COALESCE(SUM(amount), 0) FROM transactions " +
            "WHERE deleted = 0 AND type = 'income' AND date >= :start AND date < :end"
    )
    fun observeMonthIncome(start: String, end: String): Flow<Double>

    @Query(
        "SELECT COALESCE(SUM(amount), 0) FROM transactions " +
            "WHERE deleted = 0 AND type = 'expense' AND date >= :start AND date < :end"
    )
    fun observeMonthExpense(start: String, end: String): Flow<Double>

    @Query(
        "SELECT COALESCE(SUM(CASE WHEN type = 'income' THEN amount ELSE -amount END), 0) " +
            "FROM transactions WHERE deleted = 0"
    )
    fun observeTotalBalance(): Flow<Double>

    @Query(
        "SELECT category, type, SUM(amount) AS total FROM transactions " +
            "WHERE deleted = 0 AND date >= :start AND date < :end " +
            "GROUP BY category, type ORDER BY total DESC"
    )
    fun observeCategoryTotals(start: String, end: String): Flow<List<CategoryTotalRow>>

    // ---------- Local writes ----------

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(entity: TransactionEntity): Long

    @Query("UPDATE transactions SET deleted = 1, dirty = 1 WHERE localId = :localId")
    suspend fun softDelete(localId: Long)

    // ---------- Sync ----------

    @Query("SELECT * FROM transactions WHERE dirty = 1")
    suspend fun getDirty(): List<TransactionEntity>

    @Query("SELECT * FROM transactions WHERE uuid = :uuid LIMIT 1")
    suspend fun getByUuid(uuid: String): TransactionEntity?

    @Query(
        "UPDATE transactions SET dirty = 0, serverId = :serverId, serverUpdatedAt = :serverUpdatedAt " +
            "WHERE localId = :localId"
    )
    suspend fun markSynced(localId: Long, serverId: Long?, serverUpdatedAt: String?)

    @Query("DELETE FROM transactions WHERE localId = :localId")
    suspend fun hardDelete(localId: Long)
}
