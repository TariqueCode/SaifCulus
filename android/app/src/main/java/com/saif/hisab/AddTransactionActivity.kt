package com.saif.hisab

import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.datepicker.MaterialDatePicker
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.saif.hisab.data.CategoryEntity
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

class AddTransactionActivity : BaseActivity() {

    private lateinit var toolbar: MaterialToolbar
    private lateinit var toggleType: MaterialButtonToggleGroup
    private lateinit var etAmount: TextInputEditText
    private lateinit var spCategory: Spinner
    private lateinit var etNote: TextInputEditText
    private lateinit var etDate: TextInputEditText
    private lateinit var btnSave: Button
    private lateinit var pbAdd: ProgressBar

    private var selectedType: String = "expense"
    private var selectedDate: LocalDate = LocalDate.now()

    /** > 0 when editing an existing transaction instead of adding a new one. */
    private var editId: Long = 0

    /** Custom categories for both types, kept current from Room. */
    private var customCategories: List<CategoryEntity> = emptyList()

    /** Category name to select in the spinner once its data is (re)built. */
    private var pendingCategory: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_transaction)

        editId = intent.getLongExtra(EXTRA_EDIT_ID, 0)

        toolbar = findViewById(R.id.toolbarAdd)
        toolbar.setNavigationOnClickListener { finish() }
        toolbar.title = getString(
            if (editId > 0) R.string.edit_title else R.string.add_title
        )

        toggleType = findViewById(R.id.toggleType)
        etAmount = findViewById(R.id.etAmount)
        spCategory = findViewById(R.id.spCategory)
        etNote = findViewById(R.id.etNote)
        etDate = findViewById(R.id.etDate)
        btnSave = findViewById(R.id.btnSave)
        pbAdd = findViewById(R.id.pbAdd)
        val btnManageCategories: MaterialButton = findViewById(R.id.btnManageCategories)

        toggleType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                // Remember the current pick so switching back restores it when
                // it exists for the other type too; otherwise keep it simple.
                pendingCategory = spCategory.selectedItem?.toString() ?: pendingCategory
                selectedType = if (checkedId == R.id.btnTypeIncome) "income" else "expense"
                updateCategories()
            }
        }
        // Default selection: expense (edit mode overrides this after loading).
        toggleType.check(R.id.btnTypeExpense)
        updateCategories()

        updateDateText()
        etDate.setOnClickListener { pickDate() }
        btnSave.setOnClickListener { doSave() }
        btnManageCategories.setOnClickListener { showManageCategories() }

        // Custom categories stream in from Room; the spinner rebuilds on change.
        lifecycleScope.launch {
            repository.observeCategories().collect { categories ->
                customCategories = categories
                updateCategories()
            }
        }

        if (editId > 0) loadForEdit()
    }

    private fun loadForEdit() {
        lifecycleScope.launch {
            val txn = repository.getTransaction(editId) ?: return@launch
            selectedType = txn.type
            // check() fires the toggle listener (which rebuilds the spinner);
            // set the wanted category only afterwards so the listener's own
            // selection bookkeeping cannot clobber it.
            toggleType.check(
                if (txn.type == "income") R.id.btnTypeIncome else R.id.btnTypeExpense
            )
            pendingCategory = txn.category
            updateCategories()
            etAmount.setText(formatAmountForInput(txn.amount))
            etNote.setText(txn.note.orEmpty())
            selectedDate = try {
                LocalDate.parse(txn.date, apiDateFormatter)
            } catch (e: Exception) {
                LocalDate.now()
            }
            updateDateText()
        }
    }

    private fun formatAmountForInput(amount: Double): String =
        if (amount % 1.0 == 0.0) amount.toLong().toString() else amount.toString()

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
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            names
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spCategory.adapter = adapter
        val wanted = pendingCategory
        if (wanted != null) {
            val index = names.indexOf(wanted)
            if (index >= 0) spCategory.setSelection(index)
        }
    }

    // ---------- Custom category management ----------

    private fun showManageCategories() {
        val mine = customCategories.filter { it.type == selectedType }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.manage_categories)
            .setPositiveButton(R.string.add_category) { _, _ -> showAddCategory() }
            .setNegativeButton(R.string.btn_cancel, null)
        if (mine.isEmpty()) {
            builder.setMessage(R.string.no_custom_categories)
        } else {
            builder.setItems(mine.map { it.name }.toTypedArray()) { _, which ->
                confirmDeleteCategory(mine[which])
            }
        }
        builder.show()
    }

    private fun showAddCategory() {
        val input = EditText(this).apply {
            hint = getString(R.string.category_name_hint)
            setSingleLine(true)
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = android.widget.FrameLayout(this).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.add_category)
            .setView(container)
            .setPositiveButton(R.string.btn_add) { _, _ ->
                val name = input.text?.toString()?.trim().orEmpty()
                if (name.isEmpty()) {
                    toast(getString(R.string.category_empty_name))
                } else {
                    lifecycleScope.launch {
                        val added = repository.addCategory(name, selectedType)
                        if (added) {
                            pendingCategory = name
                            toast(getString(R.string.category_added))
                        } else {
                            toast(getString(R.string.category_exists))
                        }
                    }
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun confirmDeleteCategory(category: CategoryEntity) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.delete_category_title)
            .setMessage(getString(R.string.delete_category_message, category.name))
            .setPositiveButton(R.string.btn_delete) { _, _ ->
                lifecycleScope.launch {
                    repository.deleteCategory(category.id)
                    toast(getString(R.string.category_deleted))
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    // ---------- Date / save ----------

    private fun updateDateText() {
        etDate.setText(selectedDate.pretty())
    }

    private fun pickDate() {
        // Material date picker: follows the app theme (colors, mode, shape)
        // unlike the framework DatePickerDialog.
        val selection = selectedDate.atStartOfDay(ZoneOffset.UTC)
            .toInstant().toEpochMilli()
        val picker = MaterialDatePicker.Builder.datePicker()
            .setTitleText(R.string.hint_date)
            .setSelection(selection)
            .build()
        picker.addOnPositiveButtonClickListener { millis ->
            selectedDate = Instant.ofEpochMilli(millis)
                .atZone(ZoneOffset.UTC).toLocalDate()
            updateDateText()
        }
        picker.show(supportFragmentManager, "date_picker")
    }

    private fun doSave() {
        val amountText = etAmount.text?.toString()?.trim().orEmpty()
        val amount = amountText.toDoubleOrNull()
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
        val date = selectedDate.format(apiDateFormatter)

        // Saved to Room immediately — works offline and in guest mode.
        // The repository fires a background sync if the user is logged in.
        setLoading(true)
        lifecycleScope.launch {
            if (editId > 0) {
                repository.updateTransaction(editId, selectedType, amount, category, note, date)
                toast(getString(R.string.transaction_updated))
            } else {
                repository.addTransaction(selectedType, amount, category, note, date)
                toast(getString(R.string.transaction_added))
            }
            setLoading(false)
            finish()
        }
    }

    private fun setLoading(loading: Boolean) {
        pbAdd.visibility = if (loading) View.VISIBLE else View.GONE
        btnSave.isEnabled = !loading
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        /** localId of the transaction to edit; absent/0 means "add new". */
        const val EXTRA_EDIT_ID = "edit_id"
    }
}
