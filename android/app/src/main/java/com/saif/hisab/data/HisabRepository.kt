package com.saif.hisab.data

import com.saif.hisab.ApiClient
import com.saif.hisab.MonthBar
import com.saif.hisab.Session
import com.saif.hisab.shortLabel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import java.time.YearMonth
import java.util.UUID
import kotlin.coroutines.resume

/** Everything the dashboard shows for one month, all computed from Room. */
data class MonthData(
    val income: Double = 0.0,
    val expense: Double = 0.0,
    val totalBalance: Double = 0.0,
    val categories: List<CategoryTotalRow> = emptyList(),
    val transactions: List<TransactionEntity> = emptyList()
)

sealed class SyncResult {
    data class Success(val serverTime: String) : SyncResult()
    object NotLoggedIn : SyncResult()
    data class Failed(val error: String?) : SyncResult()
}

/**
 * Single access point for transaction data. All reads/writes hit Room first;
 * sync with the cloud happens in the background and only when logged in.
 */
class HisabRepository(
    private val dao: TransactionDao,
    private val categoryDao: CategoryDao
) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ---------- Observation ----------

    fun observeMonth(month: YearMonth): Flow<MonthData> {
        val start = month.atDay(1).toString()
        val end = month.plusMonths(1).atDay(1).toString()
        return combine(
            dao.observeMonthIncome(start, end),
            dao.observeMonthExpense(start, end),
            dao.observeTotalBalance(),
            dao.observeCategoryTotals(start, end),
            dao.observeMonthTransactions(start, end)
        ) { income, expense, balance, categories, transactions ->
            MonthData(income, expense, balance, categories, transactions)
        }
    }

    // ---------- Local writes (work fully offline) ----------

    suspend fun addTransaction(
        type: String,
        amount: Double,
        category: String,
        note: String?,
        date: String
    ) {
        dao.insert(
            TransactionEntity(
                uuid = UUID.randomUUID().toString(),
                type = type,
                amount = amount,
                category = category,
                note = note?.takeIf { it.isNotEmpty() },
                date = date,
                dirty = true
            )
        )
        triggerSync()
    }

    suspend fun deleteTransaction(localId: Long) {
        dao.softDelete(localId)
        triggerSync()
    }

    suspend fun getTransaction(localId: Long): TransactionEntity? = dao.getByLocalId(localId)

    /** Edits a transaction in place (same uuid), marked dirty for sync. */
    suspend fun updateTransaction(
        localId: Long,
        type: String,
        amount: Double,
        category: String,
        note: String?,
        date: String
    ) {
        dao.updateTransaction(
            localId, type, amount, category,
            note?.takeIf { it.isNotEmpty() }, date
        )
        triggerSync()
    }

    /** All-time balance + total visible transaction count (profile stats). */
    fun observeProfileStats(): Flow<Pair<Double, Int>> =
        combine(dao.observeTotalBalance(), dao.observeTotalCount()) { balance, count ->
            balance to count
        }

    // ---------- Custom categories (local only) ----------

    fun observeCategories(): Flow<List<CategoryEntity>> = categoryDao.observeAll()

    /** Returns false when a category with this name already exists for the type. */
    suspend fun addCategory(name: String, type: String): Boolean {
        return try {
            categoryDao.insert(CategoryEntity(name = name, type = type))
            true
        } catch (e: Exception) {
            false
        }
    }

    suspend fun deleteCategory(id: Long) {
        categoryDao.deleteById(id)
    }

    // ---------- Chart ----------

    /** Income/expense totals for the last 6 months (oldest first), zero-filled. */
    fun observeChartData(): Flow<List<MonthBar>> {
        val now = YearMonth.now()
        val start = now.minusMonths(5)
        return dao.observeMonthlyTotals(start.atDay(1).toString()).map { rows ->
            (0..5).map { offset ->
                val month = start.plusMonths(offset.toLong())
                val key = month.toString() // "YYYY-MM"
                val income = rows.firstOrNull { it.month == key && it.type == "income" }?.total ?: 0.0
                val expense = rows.firstOrNull { it.month == key && it.type == "expense" }?.total ?: 0.0
                MonthBar(month.shortLabel(), income, expense)
            }
        }
    }

    // ---------- Export ----------

    /** All visible transactions of [month], oldest first (for CSV/PDF export). */
    suspend fun getMonthTransactions(month: YearMonth): List<TransactionEntity> {
        val start = month.atDay(1).toString()
        val end = month.plusMonths(1).atDay(1).toString()
        return dao.getMonthTransactionsOnce(start, end)
    }

    // ---------- Sync ----------

    /** Fire-and-forget sync used after local changes and at dashboard start. */
    fun triggerSync() {
        if (!Session.isLoggedIn()) return
        scope.launch { syncNow() }
    }

    /**
     * One sync round: upload every dirty row, then apply everything the server
     * returns (rows changed since [Session.lastSync]) and remember the new
     * server time. Never throws — failures come back as [SyncResult.Failed].
     */
    suspend fun syncNow(): SyncResult {
        val token = Session.token()
        if (token.isNullOrEmpty()) return SyncResult.NotLoggedIn

        val dirtyRows = dao.getDirty()
        val uploadedIds = dirtyRows.map { it.localId }.toSet()

        val upserts = JSONArray()
        for (row in dirtyRows) {
            upserts.put(
                JSONObject()
                    .put("uuid", row.uuid)
                    .put("type", row.type)
                    .put("amount", row.amount)
                    .put("category", row.category)
                    .put("note", row.note ?: JSONObject.NULL)
                    .put("date", row.date)
                    .put("deleted", if (row.deleted) 1 else 0)
            )
        }

        val (ok, json, error) = callSync(token, Session.lastSync(), upserts)
        if (!ok || json == null) return SyncResult.Failed(error)

        val serverTime = json.optString("server_time", "")
        val items = json.optJSONArray("items")
        if (items != null) {
            for (i in 0 until items.length()) {
                applyServerItem(items.getJSONObject(i), uploadedIds)
            }
        }
        if (serverTime.isNotEmpty()) {
            Session.setLastSync(serverTime)
        }
        return SyncResult.Success(serverTime)
    }

    /**
     * Applies one server row locally, keyed by uuid. Server state wins: the row
     * is overwritten and marked clean. A row that became dirty *during* this
     * sync (it was not part of the upload snapshot) is left untouched so a
     * newer local edit is never clobbered.
     */
    private suspend fun applyServerItem(item: JSONObject, uploadedIds: Set<Long>) {
        val uuid = item.optString("uuid", "")
        if (uuid.isEmpty()) return
        val deleted = item.optInt("deleted", 0) == 1
        val serverId = if (item.has("server_id") && !item.isNull("server_id")) {
            item.optLong("server_id")
        } else {
            null
        }
        val updatedAt = item.optString("updated_at", "").takeIf { it.isNotEmpty() }

        val existing = dao.getByUuid(uuid)
        if (existing != null && existing.dirty && existing.localId !in uploadedIds) {
            return // edited locally while the sync was running — keep the local copy
        }

        if (deleted) {
            if (existing != null) dao.hardDelete(existing.localId)
            return
        }

        val merged = TransactionEntity(
            localId = existing?.localId ?: 0,
            uuid = uuid,
            serverId = serverId,
            type = item.optString("type", "expense"),
            amount = item.optDouble("amount", 0.0),
            category = item.optString("category", ""),
            note = if (item.isNull("note")) null else item.optString("note", "").takeIf { it.isNotEmpty() },
            date = item.optString("date", ""),
            deleted = false,
            dirty = false,
            serverUpdatedAt = updatedAt
        )
        // REPLACE insert keeps the same localId, so observers see one update.
        dao.insert(merged)
    }

    private suspend fun callSync(
        token: String,
        since: String?,
        upserts: JSONArray
    ): Triple<Boolean, JSONObject?, String?> =
        suspendCancellableCoroutine { cont ->
            ApiClient.sync(token, since, upserts) { ok, json, error ->
                if (cont.isActive) cont.resume(Triple(ok, json, error))
            }
        }
}
