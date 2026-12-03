package com.saif.hisab

import android.content.Intent
import android.os.Bundle
import android.text.InputType
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.widget.addTextChangedListener
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.saif.hisab.data.MonthData
import com.saif.hisab.data.SyncResult
import com.saif.hisab.data.TransactionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.YearMonth

class MainActivity : BaseActivity() {

    private lateinit var toolbar: MaterialToolbar
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var tvWelcome: TextView
    private lateinit var tvAccountStatus: TextView
    private lateinit var tvSyncStatus: TextView
    private lateinit var btnAccountAction: MaterialButton
    private lateinit var tvBalance: TextView
    private lateinit var tvIncome: TextView
    private lateinit var tvExpense: TextView
    private lateinit var tvMonth: TextView
    private lateinit var layoutEmpty: LinearLayout
    private lateinit var tvEmptyText: TextView
    private lateinit var tvCategoryEmpty: TextView
    private lateinit var pbMain: ProgressBar
    private lateinit var rvTransactions: RecyclerView
    private lateinit var rvCategories: RecyclerView
    private lateinit var etSearch: TextInputEditText
    private lateinit var chartView: MonthlyChartView
    private lateinit var tvBudgetStatus: TextView
    private lateinit var pbBudget: LinearProgressIndicator
    private lateinit var btnBudgetAction: MaterialButton

    private val transactionAdapter = TransactionAdapter(
        onClick = { txn -> openEdit(txn) },
        onLongPress = { txn -> confirmDelete(txn) }
    )
    private val categoryAdapter = CategoryAdapter()

    private val monthFlow = MutableStateFlow(YearMonth.now())
    private var animateNextListBind = true
    private var syncJob: Job? = null

    /** Latest unfiltered month data (source for budget + exports). */
    private var currentData: MonthData = MonthData()
    private var searchQuery: String = ""

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        toolbar = findViewById(R.id.toolbar)
        toolbar.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                R.id.action_sync -> {
                    manualSync(showToast = true)
                    true
                }
                R.id.action_logout -> {
                    logout()
                    true
                }
                R.id.action_lang_bn -> {
                    switchLanguage(Session.LANG_BN)
                    true
                }
                R.id.action_lang_en -> {
                    switchLanguage(Session.LANG_EN)
                    true
                }
                R.id.action_theme_system -> {
                    switchThemeMode(Session.THEME_SYSTEM)
                    true
                }
                R.id.action_theme_light -> {
                    switchThemeMode(Session.THEME_LIGHT)
                    true
                }
                R.id.action_theme_dark -> {
                    switchThemeMode(Session.THEME_DARK)
                    true
                }
                R.id.action_set_budget -> {
                    showBudgetDialog()
                    true
                }
                R.id.action_export_csv -> {
                    exportStatement(pdf = false)
                    true
                }
                R.id.action_export_pdf -> {
                    exportStatement(pdf = true)
                    true
                }
                else -> false
            }
        }

        swipeRefresh = findViewById(R.id.swipeRefresh)
        tvWelcome = findViewById(R.id.tvWelcome)
        tvAccountStatus = findViewById(R.id.tvAccountStatus)
        tvSyncStatus = findViewById(R.id.tvSyncStatus)
        btnAccountAction = findViewById(R.id.btnAccountAction)
        tvBalance = findViewById(R.id.tvBalance)
        tvIncome = findViewById(R.id.tvIncome)
        tvExpense = findViewById(R.id.tvExpense)
        tvMonth = findViewById(R.id.tvMonth)
        layoutEmpty = findViewById(R.id.layoutEmpty)
        tvEmptyText = findViewById(R.id.tvEmptyText)
        tvCategoryEmpty = findViewById(R.id.tvCategoryEmpty)
        pbMain = findViewById(R.id.pbMain)
        rvTransactions = findViewById(R.id.rvTransactions)
        rvCategories = findViewById(R.id.rvCategories)
        etSearch = findViewById(R.id.etSearch)
        chartView = findViewById(R.id.chartView)
        tvBudgetStatus = findViewById(R.id.tvBudgetStatus)
        pbBudget = findViewById(R.id.pbBudget)
        btnBudgetAction = findViewById(R.id.btnBudgetAction)

        val btnPrev: Button = findViewById(R.id.btnPrevMonth)
        val btnNext: Button = findViewById(R.id.btnNextMonth)
        val fabAdd: FloatingActionButton = findViewById(R.id.fabAdd)

        rvTransactions.layoutManager = LinearLayoutManager(this)
        rvTransactions.adapter = transactionAdapter
        rvTransactions.isNestedScrollingEnabled = false

        rvCategories.layoutManager = LinearLayoutManager(this)
        rvCategories.adapter = categoryAdapter
        rvCategories.isNestedScrollingEnabled = false

        swipeRefresh.setColorSchemeResources(R.color.primary)
        swipeRefresh.setOnRefreshListener {
            // Local data is always current; pull-to-refresh means "sync now".
            if (Session.isLoggedIn()) {
                manualSync(showToast = false)
            } else {
                swipeRefresh.isRefreshing = false
            }
        }

        btnPrev.setOnClickListener {
            animateNextListBind = true
            monthFlow.value = monthFlow.value.minusMonths(1)
        }
        btnNext.setOnClickListener {
            animateNextListBind = true
            monthFlow.value = monthFlow.value.plusMonths(1)
        }
        fabAdd.setOnClickListener {
            startActivity(Intent(this, AddTransactionActivity::class.java))
        }
        btnAccountAction.setOnClickListener {
            if (Session.isLoggedIn()) {
                logout()
            } else {
                startActivity(
                    Intent(this, LoginActivity::class.java)
                        .putExtra(LoginActivity.EXTRA_FORCE_LOGIN, true)
                )
            }
        }
        btnBudgetAction.setOnClickListener { showBudgetDialog() }

        etSearch.addTextChangedListener {
            searchQuery = it?.toString()?.trim().orEmpty()
            bindData(currentData)
        }

        refreshAccountBar()
        refreshMenuStates()

        // All dashboard data comes from Room; it updates itself on any change.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    monthFlow.flatMapLatest { month -> repository.observeMonth(month) }
                        .collect { data ->
                            tvMonth.text = monthFlow.value.label()
                            currentData = data
                            bindData(data)
                        }
                }
                launch {
                    repository.observeChartData().collect { bars ->
                        chartView.bars = bars
                    }
                }
            }
        }

        // Sync on dashboard start (merges any guest data into the account).
        if (Session.isLoggedIn()) {
            manualSync(showToast = false)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshAccountBar()
        refreshSyncStatus()
        refreshBudget()
    }

    private fun bindData(data: MonthData) {
        tvIncome.text = data.income.formatMoney()
        tvExpense.text = data.expense.formatMoney()
        tvBalance.text = data.totalBalance.formatMoney()

        val categories = data.categories.map { it.toSummary() }
        categoryAdapter.submit(categories)
        tvCategoryEmpty.visibility = if (categories.isEmpty()) View.VISIBLE else View.GONE

        val query = searchQuery
        val visible = if (query.isEmpty()) {
            data.transactions
        } else {
            data.transactions.filter { txn ->
                txn.note?.contains(query, ignoreCase = true) == true ||
                    txn.category.contains(query, ignoreCase = true) ||
                    localizedCategoryName(txn.category).contains(query, ignoreCase = true)
            }
        }
        val items = visible.groupedByDate()
        transactionAdapter.submit(items)
        val showEmpty = items.isEmpty()
        layoutEmpty.visibility = if (showEmpty) View.VISIBLE else View.GONE
        rvTransactions.visibility = if (showEmpty) View.GONE else View.VISIBLE
        if (showEmpty) {
            tvEmptyText.text = getString(
                if (data.transactions.isEmpty()) {
                    R.string.empty_transactions
                } else {
                    R.string.search_no_results
                }
            )
        }
        if (animateNextListBind && items.isNotEmpty()) {
            rvTransactions.scheduleLayoutAnimation()
            animateNextListBind = false
        }
        refreshBudget()
    }

    // ---------- Budget ----------

    private fun refreshBudget() {
        val budget = Session.budget()
        if (budget <= 0.0) {
            tvBudgetStatus.text = getString(R.string.budget_not_set)
            tvBudgetStatus.setTextColor(
                ContextCompat.getColor(this, R.color.text_secondary)
            )
            pbBudget.visibility = View.GONE
            btnBudgetAction.text = getString(R.string.budget_set_btn)
            return
        }
        btnBudgetAction.text = getString(R.string.budget_edit_btn)
        val spent = currentData.expense
        val ratio = if (budget > 0) spent / budget else 0.0
        pbBudget.visibility = View.VISIBLE
        pbBudget.setProgressCompat((ratio * 100).toInt().coerceIn(0, 100), true)
        val progressText = getString(
            R.string.budget_progress, spent.formatMoney(), budget.formatMoney()
        )
        when {
            ratio >= 1.0 -> {
                tvBudgetStatus.text = getString(R.string.budget_over) + "\n" + progressText
                tvBudgetStatus.setTextColor(ContextCompat.getColor(this, R.color.expense))
                pbBudget.setIndicatorColor(ContextCompat.getColor(this, R.color.expense))
            }
            ratio > 0.9 -> {
                tvBudgetStatus.text = progressText
                tvBudgetStatus.setTextColor(ContextCompat.getColor(this, R.color.warning))
                pbBudget.setIndicatorColor(ContextCompat.getColor(this, R.color.warning))
            }
            else -> {
                tvBudgetStatus.text = progressText
                tvBudgetStatus.setTextColor(
                    ContextCompat.getColor(this, R.color.text_secondary)
                )
                pbBudget.setIndicatorColor(ContextCompat.getColor(this, R.color.primary))
            }
        }
    }

    private fun showBudgetDialog() {
        val current = Session.budget()
        val input = EditText(this).apply {
            hint = getString(R.string.budget_hint)
            inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_FLAG_DECIMAL
            setSingleLine(true)
            if (current > 0) {
                setText(
                    if (current % 1.0 == 0.0) current.toLong().toString() else current.toString()
                )
            }
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(input)
        }
        val builder = AlertDialog.Builder(this)
            .setTitle(R.string.budget_dialog_title)
            .setView(container)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val value = input.text?.toString()?.trim()?.toDoubleOrNull()
                if (value == null || value <= 0.0) {
                    toast(getString(R.string.budget_invalid))
                } else {
                    Session.setBudget(value)
                    toast(getString(R.string.budget_saved))
                    refreshBudget()
                }
            }
            .setNegativeButton(R.string.btn_cancel, null)
        if (current > 0) {
            builder.setNeutralButton(R.string.budget_remove) { _, _ ->
                Session.setBudget(0.0)
                toast(getString(R.string.budget_removed))
                refreshBudget()
            }
        }
        builder.show()
    }

    // ---------- Export (CSV / PDF) ----------

    private fun exportStatement(pdf: Boolean) {
        if (currentData.transactions.isEmpty()) {
            toast(getString(R.string.export_empty))
            return
        }
        val month = monthFlow.value
        val snapshot = currentData
        lifecycleScope.launch {
            try {
                val file = withContext(Dispatchers.IO) {
                    val chronological = repository.getMonthTransactions(month)
                    val exportData = MonthData(
                        income = snapshot.income,
                        expense = snapshot.expense,
                        totalBalance = snapshot.totalBalance,
                        categories = snapshot.categories,
                        transactions = chronological
                    )
                    if (pdf) {
                        StatementExporter.buildPdf(this@MainActivity, month, exportData)
                    } else {
                        StatementExporter.buildCsv(this@MainActivity, month, exportData)
                    }
                }
                shareFile(file, if (pdf) "application/pdf" else "text/csv")
            } catch (e: Exception) {
                toast(getString(R.string.export_failed))
            }
        }
    }

    private fun shareFile(file: File, mimeType: String) {
        val uri = FileProvider.getUriForFile(this, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mimeType
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, getString(R.string.share_title)))
    }

    // ---------- Edit / delete ----------

    private fun openEdit(txn: TransactionEntity) {
        startActivity(
            Intent(this, AddTransactionActivity::class.java)
                .putExtra(AddTransactionActivity.EXTRA_EDIT_ID, txn.localId)
        )
    }

    private fun confirmDelete(txn: TransactionEntity) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_title)
            .setMessage(
                getString(
                    R.string.delete_message,
                    localizedCategoryName(txn.category),
                    txn.amount.formatMoney()
                )
            )
            .setPositiveButton(R.string.btn_delete) { _, _ -> doDelete(txn) }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun doDelete(txn: TransactionEntity) {
        lifecycleScope.launch {
            repository.deleteTransaction(txn.localId)
            toast(getString(R.string.transaction_deleted))
        }
    }

    // ---------- Account / sync status ----------

    private fun refreshAccountBar() {
        if (Session.isLoggedIn()) {
            val name = Session.displayName().orEmpty()
            tvWelcome.text = getString(R.string.welcome_user, name)
            tvAccountStatus.text = name
            btnAccountAction.text = getString(R.string.logout)
            btnAccountAction.setIconResource(R.drawable.ic_logout)
        } else {
            tvWelcome.text = getString(R.string.welcome_guest)
            tvAccountStatus.text = getString(R.string.guest_mode)
            btnAccountAction.text = getString(R.string.btn_login)
            btnAccountAction.setIconResource(R.drawable.ic_login)
        }
        toolbar.menu.findItem(R.id.action_sync)?.isVisible = Session.isLoggedIn()
        toolbar.menu.findItem(R.id.action_logout)?.isVisible = Session.isLoggedIn()
        refreshSyncStatus()
    }

    private fun refreshMenuStates() {
        val checkedId = when (Session.themeMode()) {
            Session.THEME_LIGHT -> R.id.action_theme_light
            Session.THEME_DARK -> R.id.action_theme_dark
            else -> R.id.action_theme_system
        }
        toolbar.menu.findItem(checkedId)?.isChecked = true
    }

    private fun refreshSyncStatus() {
        if (!Session.isLoggedIn()) {
            tvSyncStatus.text = getString(R.string.sync_guest_hint)
            return
        }
        val last = Session.lastSync()
        tvSyncStatus.text = if (last != null) {
            getString(R.string.sync_last, last.localizedDigits())
        } else {
            getString(R.string.sync_never)
        }
    }

    private fun manualSync(showToast: Boolean) {
        if (!Session.isLoggedIn()) {
            swipeRefresh.isRefreshing = false
            return
        }
        if (syncJob?.isActive == true) return
        tvSyncStatus.text = getString(R.string.syncing)
        pbMain.visibility = View.VISIBLE
        syncJob = lifecycleScope.launch {
            val result = repository.syncNow()
            pbMain.visibility = View.GONE
            swipeRefresh.isRefreshing = false
            when (result) {
                is SyncResult.Success -> {
                    refreshSyncStatus()
                    if (showToast) toast(getString(R.string.sync_done))
                }
                is SyncResult.Failed -> {
                    tvSyncStatus.text = getString(R.string.sync_offline)
                    if (showToast) toast(getString(R.string.sync_failed))
                }
                SyncResult.NotLoggedIn -> refreshSyncStatus()
            }
        }
    }

    private fun logout() {
        Session.clear()
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }
}
