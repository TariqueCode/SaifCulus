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
    private val categoryDao: CategoryDao,
    private val recurringDao: RecurringDao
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

    // ---------- Recurring transactions (rules are local only) ----------

    fun observeRecurring(): Flow<List<RecurringEntity>> = recurringDao.observeAll()

    suspend fun addRecurring(
        type: String,
        amount: Double,
        category: String,
        note: String?,
        dayOfMonth: Int
    ) {
        recurringDao.insert(
            RecurringEntity(
                type = type,
                amount = amount,
                category = category,
                note = note?.takeIf { it.isNotEmpty() },
                dayOfMonth = dayOfMonth.coerceIn(1, 28)
            )
        )
        generateDueRecurring()
    }

    suspend fun setRecurringActive(id: Long, active: Boolean) {
        recurringDao.setActive(id, active)
        if (active) generateDueRecurring()
    }

    suspend fun deleteRecurring(id: Long) {
        recurringDao.deleteById(id)
    }

    /**
     * Adds this month's transaction for every active rule whose day has
     * arrived and that has not run yet this month. Idempotent — safe to
     * call on every app start. Generated rows are ordinary transactions
     * (own uuid, marked dirty), so they sync like any other entry.
     */
    suspend fun generateDueRecurring() {
        val today = java.time.LocalDate.now()
        val thisMonth = java.time.YearMonth.now().toString() // "YYYY-MM"
        var generated = false
        for (rule in recurringDao.getActiveOnce()) {
            if (rule.lastRunMonth == thisMonth) continue
            if (today.dayOfMonth < rule.dayOfMonth) continue
            val date = java.time.YearMonth.now().atDay(rule.dayOfMonth).toString()
            dao.insert(
                TransactionEntity(
                    uuid = UUID.randomUUID().toString(),
                    type = rule.type,
                    amount = rule.amount,
                    category = rule.category,
                    note = rule.note,
                    date = date,
                    dirty = true
                )
            )
            recurringDao.setLastRunMonth(rule.id, thisMonth)
            generated = true
        }
        if (generated) triggerSync()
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

    // ---------- File backup & restore ----------

    /** Outcome of a backup restore: how many rows were merged in. */
    data class RestoreResult(val transactions: Int, val categories: Int)

    /**
     * Builds the full local backup as one JSON document: every transaction
     * (including soft-deleted tombstones, with uuids and deleted flags),
     * the custom categories, and the monthly budget. The document carries
     * a format marker and a format version so restore can validate it
     * strictly. Works in guest mode too — everything here is local data.
     */
    suspend fun buildBackupJson(): JSONObject {
        val transactions = JSONArray()
        for (row in dao.getAllForBackup()) {
            transactions.put(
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
        val categories = JSONArray()
        for (category in categoryDao.getAllOnce()) {
            categories.put(
                JSONObject()
                    .put("name", category.name)
                    .put("type", category.type)
            )
        }
        return JSONObject()
            .put("format", BACKUP_FORMAT)
            .put("version", BACKUP_VERSION)
            .put(
                "exported_at",
                java.time.LocalDateTime.now().format(
                    java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                )
            )
            .put("transactions", transactions)
            .put("categories", categories)
            .put("budget", Session.budget())
    }

    /**
     * Merges a backup document into the local database. Validation is
     * strict — the root must carry our format marker and version, and
     * every item must be well-formed; anything else throws
     * [IllegalArgumentException] BEFORE any row is written, so a bad file
     * can never half-apply. Merging follows the same apply-by-uuid
     * semantics as sync (insert or overwrite by uuid); restored rows are
     * marked dirty so they upload on the next sync when signed in.
     * A tombstone for an unknown uuid is inserted as a deleted+dirty row,
     * so the deletion can still propagate through sync later.
     */
    suspend fun restoreFromBackup(root: JSONObject): RestoreResult {
        require(root.optString("format", "") == BACKUP_FORMAT) { "bad format marker" }
        require(root.optInt("version", -1) == BACKUP_VERSION) { "bad format version" }
        val txnArray = root.optJSONArray("transactions")
            ?: throw IllegalArgumentException("missing transactions")
        val catArray = root.optJSONArray("categories") ?: JSONArray()

        // Parse and validate EVERYTHING first; write nothing until the
        // whole document is known to be well-formed.
        val parsedTxns = ArrayList<TransactionEntity>(txnArray.length())
        for (i in 0 until txnArray.length()) {
            val item = txnArray.optJSONObject(i)
                ?: throw IllegalArgumentException("bad transaction item")
            val uuid = item.optString("uuid", "")
            require(uuid.matches(UUID_REGEX)) { "bad uuid" }
            val type = item.optString("type", "")
            require(type == "income" || type == "expense") { "bad type" }
            require(item.has("amount") && !item.isNull("amount")) { "bad amount" }
            val amount = item.optDouble("amount", Double.NaN)
            require(amount.isFinite()) { "bad amount" }
            val category = item.optString("category", "")
            require(category.isNotEmpty()) { "bad category" }
            val date = item.optString("date", "")
            require(date.matches(DATE_REGEX)) { "bad date" }
            val note = if (item.isNull("note")) null
            else item.optString("note", "").takeIf { it.isNotEmpty() }
            val deleted = item.optInt("deleted", 0) == 1
            parsedTxns.add(
                TransactionEntity(
                    uuid = uuid, type = type, amount = amount,
                    category = category, note = note, date = date,
                    deleted = deleted, dirty = true
                )
            )
        }
        val parsedCats = ArrayList<CategoryEntity>(catArray.length())
        for (i in 0 until catArray.length()) {
            val item = catArray.optJSONObject(i)
                ?: throw IllegalArgumentException("bad category item")
            val name = item.optString("name", "")
            val type = item.optString("type", "")
            require(name.isNotEmpty() && (type == "income" || type == "expense")) {
                "bad category"
            }
            parsedCats.add(CategoryEntity(name = name, type = type))
        }
        val budget = if (root.has("budget") && !root.isNull("budget")) {
            root.optDouble("budget", 0.0).takeIf { it.isFinite() && it > 0.0 }
        } else {
            null
        }

        // Apply: insert-or-overwrite by uuid, keeping the local row id (and
        // its server id) when the row already exists here.
        for (parsed in parsedTxns) {
            val existing = dao.getByUuid(parsed.uuid)
            dao.insert(
                parsed.copy(
                    localId = existing?.localId ?: 0,
                    serverId = existing?.serverId,
                    serverUpdatedAt = existing?.serverUpdatedAt
                )
            )
        }
        var categoriesAdded = 0
        for (category in parsedCats) {
            try {
                categoryDao.insert(category)
                categoriesAdded++
            } catch (e: Exception) {
                // (type, name) already exists — merging skips duplicates.
            }
        }
        if (budget != null) {
            Session.setBudget(budget)
        }
        triggerSync()
        return RestoreResult(parsedTxns.size, categoriesAdded)
    }

    companion object {
        /** Format marker written into (and required in) backup files. */
        const val BACKUP_FORMAT = "saifculus-backup"
        const val BACKUP_VERSION = 1
        private val UUID_REGEX =
            Regex("^[A-Za-z0-9\\-]{8,36}$")
        private val DATE_REGEX =
            Regex("^\\d{4}-\\d{2}-\\d{2}$")
    }
}
