package com.saif.hisab

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.switchmaterial.SwitchMaterial
import com.google.android.material.textfield.TextInputEditText
import com.saif.hisab.data.CategoryEntity
import com.saif.hisab.data.RecurringEntity
import kotlinx.coroutines.launch

/**
 * Recurring transactions (v3.2.10): monthly rules (salary, rent, bills)
 * that add their transaction automatically when their day arrives.
 * The form mirrors AddTransactionActivity; the rule list is built in code.
 */
class RecurringActivity : BaseActivity() {

    private lateinit var toggleType: MaterialButtonToggleGroup
    private lateinit var etAmount: TextInputEditText
    private lateinit var spCategory: Spinner
    private lateinit var etNote: TextInputEditText
    private lateinit var spDay: Spinner
    private lateinit var layoutRules: LinearLayout
    private lateinit var tvRulesEmpty: TextView

    private var selectedType: String = "expense"
    private var customCategories: List<CategoryEntity> = emptyList()
    private var pendingCategory: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_recurring)

        val toolbar: MaterialToolbar = findViewById(R.id.toolbarRecurring)
        toolbar.setNavigationOnClickListener { finish() }

        toggleType = findViewById(R.id.toggleTypeR)
        etAmount = findViewById(R.id.etAmountR)
        spCategory = findViewById(R.id.spCategoryR)
        etNote = findViewById(R.id.etNoteR)
        spDay = findViewById(R.id.spDayR)
        layoutRules = findViewById(R.id.layoutRules)
        tvRulesEmpty = findViewById(R.id.tvRulesEmpty)
        val btnSave: Button = findViewById(R.id.btnSaveRule)

        toggleType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                pendingCategory = spCategory.selectedItem?.toString() ?: pendingCategory
                selectedType = if (checkedId == R.id.btnTypeIncomeR) "income" else "expense"
                updateCategories()
            }
        }
        toggleType.check(R.id.btnTypeExpenseR)
        updateCategories()

        val dayAdapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            (1..28).map { it.toString().localizedDigits() }
        )
        dayAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spDay.adapter = dayAdapter
        spDay.setSelection(0)

        btnSave.setOnClickListener { doSave() }

        lifecycleScope.launch {
            repository.observeCategories().collect { categories ->
                customCategories = categories
                updateCategories()
            }
        }
        lifecycleScope.launch {
            repository.observeRecurring().collect { rules -> renderRules(rules) }
        }
    }

    /** Spinner entries: localized defaults first, then the user's own. */
    private fun currentCategoryNames(): List<String> {
        val arrayRes = if (selectedType == "income") {
            R.array.categories_income
        } else {
            R.array.categories_expense
        }
        val defaults = resources.getStringArray(arrayRes).toList()
        val custom = customCategories
            .filter { it.type == selectedType }
            .map { it.name }
            .filter { it !in defaults }
        return defaults + custom
    }

    private fun updateCategories() {
        val names = currentCategoryNames()
        val adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, names)
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spCategory.adapter = adapter
        val wanted = pendingCategory
        if (wanted != null) {
            val index = names.indexOf(wanted)
            if (index >= 0) spCategory.setSelection(index)
        }
    }

    private fun doSave() {
        val amount = etAmount.text?.toString()?.trim()?.toDoubleOrNull()
        if (amount == null || amount <= 0.0) {
            toast(getString(R.string.amount_invalid))
            return
        }
        val category = spCategory.selectedItem?.toString().orEmpty()
        if (category.isEmpty()) {
            toast(getString(R.string.category_required))
            return
        }
        val note = etNote.text?.toString()?.trim().orEmpty()
        val day = spDay.selectedItemPosition + 1
        lifecycleScope.launch {
            repository.addRecurring(selectedType, amount, category, note, day)
            toast(getString(R.string.recurring_rule_added))
            etAmount.text?.clear()
            etNote.text?.clear()
        }
    }

    // ---------- Rule list ----------

    private fun renderRules(rules: List<RecurringEntity>) {
        layoutRules.removeAllViews()
        tvRulesEmpty.visibility = if (rules.isEmpty()) View.VISIBLE else View.GONE
        for (rule in rules) {
            layoutRules.addView(buildRuleRow(rule))
            val divider = View(this).apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT, 1
                )
                setBackgroundColor(ContextCompat.getColor(this@RecurringActivity, R.color.outline))
            }
            layoutRules.addView(divider)
        }
    }

    private fun buildRuleRow(rule: RecurringEntity): View {
        val density = resources.displayMetrics.density
        fun dp(v: Int): Int = (v * density).toInt()

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(2), dp(10), dp(2), dp(10))
        }

        val texts = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f
            )
        }
        val title = TextView(this).apply {
            text = "${rule.amount.formatMoney()}  •  ${rule.category}"
            setTextColor(ContextCompat.getColor(this@RecurringActivity, R.color.text_primary))
            textSize = 15f
        }
        val subtitleText = buildString {
            append(getString(R.string.recurring_every_month, rule.dayOfMonth))
            if (!rule.note.isNullOrEmpty()) append("  •  ").append(rule.note)
        }
        val subtitle = TextView(this).apply {
            text = subtitleText
            setTextColor(ContextCompat.getColor(this@RecurringActivity, R.color.text_secondary))
            textSize = 12f
        }
        texts.addView(title)
        texts.addView(subtitle)
        row.addView(texts)

        val toggle = SwitchMaterial(this).apply {
            isChecked = rule.active
            contentDescription = getString(R.string.recurring_title)
            setOnCheckedChangeListener { _, isChecked ->
                lifecycleScope.launch { repository.setRecurringActive(rule.id, isChecked) }
            }
        }
        row.addView(toggle)

        val delete = ImageButton(this).apply {
            setImageResource(R.drawable.ic_delete)
            background = null
            contentDescription = getString(R.string.btn_delete)
            setColorFilter(ContextCompat.getColor(this@RecurringActivity, R.color.text_secondary))
            setOnClickListener { confirmDelete(rule) }
        }
        row.addView(delete)

        return row
    }

    private fun confirmDelete(rule: RecurringEntity) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.recurring_delete_title)
            .setMessage(R.string.recurring_delete_message)
            .setPositiveButton(R.string.btn_delete) { _, _ ->
                lifecycleScope.launch {
                    repository.deleteRecurring(rule.id)
                    toast(getString(R.string.recurring_rule_deleted))
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
