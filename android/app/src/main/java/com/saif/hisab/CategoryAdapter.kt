package com.saif.hisab

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView

class CategoryAdapter : RecyclerView.Adapter<CategoryAdapter.ViewHolder>() {

    private var items: List<CategorySummary> = emptyList()

    fun submit(newItems: List<CategorySummary>) {
        items = newItems
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_category, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        holder.bind(items[position])
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val ivCatIcon: ImageView = itemView.findViewById(R.id.ivCatIcon)
        private val tvName: TextView = itemView.findViewById(R.id.tvCatName)
        private val tvTotal: TextView = itemView.findViewById(R.id.tvCatTotal)

        fun bind(item: CategorySummary) {
            tvName.text = itemView.context.localizedCategoryName(item.category)
            val isIncome = item.type == "income"
            val colorRes = if (isIncome) R.color.income else R.color.expense
            ivCatIcon.setColorFilter(ContextCompat.getColor(itemView.context, colorRes))
            tvTotal.text = (if (isIncome) "+ " else "- ") + item.total.formatMoney()
            tvTotal.setTextColor(ContextCompat.getColor(itemView.context, colorRes))
        }
    }
}
