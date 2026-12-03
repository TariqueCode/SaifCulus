package com.saif.hisab

import com.saif.hisab.data.CategoryTotalRow
import com.saif.hisab.data.TransactionEntity

/** UI model for a category aggregate row on the dashboard. */
data class CategorySummary(
    val category: String,
    val type: String, // "income" | "expense"
    val total: Double
)

fun CategoryTotalRow.toSummary(): CategorySummary = CategorySummary(category, type, total)

/** One month of the dashboard's last-6-months income vs expense chart. */
data class MonthBar(
    val label: String,
    val income: Double,
    val expense: Double
)

/** Items shown in the dashboard transaction list: date headers + entries. */
sealed class ListItem {
    data class Header(val date: String) : ListItem()
    data class Entry(val transaction: TransactionEntity) : ListItem()
}

/** Groups transactions (already sorted newest-first) under date headers. */
fun List<TransactionEntity>.groupedByDate(): List<ListItem> {
    val items = mutableListOf<ListItem>()
    var lastDate: String? = null
    for (txn in this) {
        if (txn.date != lastDate) {
            items.add(ListItem.Header(txn.date))
            lastDate = txn.date
        }
        items.add(ListItem.Entry(txn))
    }
    return items
}
