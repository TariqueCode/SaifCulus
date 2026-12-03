package com.saif.hisab

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.saif.hisab.data.TransactionEntity

class TransactionAdapter(
    private val onClick: (TransactionEntity) -> Unit,
    private val onLongPress: (TransactionEntity) -> Unit
) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

    private var items: List<ListItem> = emptyList()

    fun submit(newItems: List<ListItem>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun getItemViewType(position: Int): Int = when (items[position]) {
        is ListItem.Header -> VIEW_HEADER
        is ListItem.Entry -> VIEW_ENTRY
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return if (viewType == VIEW_HEADER) {
            HeaderViewHolder(inflater.inflate(R.layout.item_date_header, parent, false))
        } else {
            EntryViewHolder(inflater.inflate(R.layout.item_transaction, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = items[position]) {
            is ListItem.Header -> (holder as HeaderViewHolder).bind(item)
            is ListItem.Entry -> (holder as EntryViewHolder).bind(item.transaction)
        }
    }

    override fun getItemCount(): Int = items.size

    inner class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvDate: TextView = itemView.findViewById(R.id.tvDateHeader)
        fun bind(header: ListItem.Header) {
            tvDate.text = header.date.prettyDate()
        }
    }

    inner class EntryViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivTypeIcon: ImageView = itemView.findViewById(R.id.ivTypeIcon)
        private val tvCategory: TextView = itemView.findViewById(R.id.tvCategory)
        private val tvNote: TextView = itemView.findViewById(R.id.tvNote)
        private val tvAmount: TextView = itemView.findViewById(R.id.tvAmount)

        fun bind(txn: TransactionEntity) {
            tvCategory.text = itemView.context.localizedCategoryName(txn.category)
            if (txn.note.isNullOrEmpty()) {
                tvNote.visibility = View.GONE
            } else {
                tvNote.visibility = View.VISIBLE
                tvNote.text = txn.note
            }
            val isIncome = txn.type == "income"
            val colorRes = if (isIncome) R.color.income else R.color.expense
            ivTypeIcon.setImageResource(
                if (isIncome) R.drawable.ic_income else R.drawable.ic_expense
            )
            ivTypeIcon.setColorFilter(ContextCompat.getColor(itemView.context, colorRes))
            tvAmount.text = (if (isIncome) "+ " else "- ") + txn.amount.formatMoney()
            tvAmount.setTextColor(ContextCompat.getColor(itemView.context, colorRes))
            itemView.setOnClickListener { onClick(txn) }
            itemView.setOnLongClickListener {
                onLongPress(txn)
                true
            }
        }
    }

    companion object {
        private const val VIEW_HEADER = 0
        private const val VIEW_ENTRY = 1
    }
}
