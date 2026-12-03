package com.saif.hisab

import android.app.DatePickerDialog
import android.os.Bundle
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.ProgressBar
import android.widget.Spinner
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch
import java.time.LocalDate

class AddTransactionActivity : BaseActivity() {

    private lateinit var toggleType: MaterialButtonToggleGroup
    private lateinit var etAmount: TextInputEditText
    private lateinit var spCategory: Spinner
    private lateinit var etNote: TextInputEditText
    private lateinit var etDate: TextInputEditText
    private lateinit var btnSave: Button
    private lateinit var pbAdd: ProgressBar

    private var selectedType: String = "expense"
    private var selectedDate: LocalDate = LocalDate.now()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_add_transaction)

        val toolbar: MaterialToolbar = findViewById(R.id.toolbarAdd)
        toolbar.setNavigationOnClickListener { finish() }

        toggleType = findViewById(R.id.toggleType)
        etAmount = findViewById(R.id.etAmount)
        spCategory = findViewById(R.id.spCategory)
        etNote = findViewById(R.id.etNote)
        etDate = findViewById(R.id.etDate)
        btnSave = findViewById(R.id.btnSave)
        pbAdd = findViewById(R.id.pbAdd)

        toggleType.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                selectedType = if (checkedId == R.id.btnTypeIncome) "income" else "expense"
                updateCategories()
            }
        }
        // Default selection: expense.
        toggleType.check(R.id.btnTypeExpense)
        updateCategories()

        updateDateText()
        etDate.setOnClickListener { pickDate() }

        btnSave.setOnClickListener { doSave() }
    }

    private fun updateCategories() {
        val arrayRes = if (selectedType == "income") {
            R.array.categories_income
        } else {
            R.array.categories_expense
        }
        val adapter = ArrayAdapter(
            this,
            android.R.layout.simple_spinner_item,
            resources.getStringArray(arrayRes).toList()
        )
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        spCategory.adapter = adapter
    }

    private fun updateDateText() {
        etDate.setText(selectedDate.pretty())
    }

    private fun pickDate() {
        val dialog = DatePickerDialog(
            this,
            { _, year, month, dayOfMonth ->
                selectedDate = LocalDate.of(year, month + 1, dayOfMonth)
                updateDateText()
            },
            selectedDate.year,
            selectedDate.monthValue - 1,
            selectedDate.dayOfMonth
        )
        dialog.show()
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
            repository.addTransaction(selectedType, amount, category, note, date)
            setLoading(false)
            toast(getString(R.string.transaction_added))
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
}
