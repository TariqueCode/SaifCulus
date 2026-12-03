package com.saif.hisab

import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.floatingactionbutton.FloatingActionButton
import com.saif.hisab.data.MonthData
import com.saif.hisab.data.SyncResult
import com.saif.hisab.data.TransactionEntity
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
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
    private lateinit var tvCategoryEmpty: TextView
    private lateinit var pbMain: ProgressBar
    private lateinit var rvTransactions: RecyclerView
    private lateinit var rvCategories: RecyclerView

    private val transactionAdapter = TransactionAdapter { txn -> confirmDelete(txn) }
    private val categoryAdapter = CategoryAdapter()

    private val monthFlow = MutableStateFlow(YearMonth.now())
    private var animateNextListBind = true
    private var syncJob: Job? = null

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
        tvCategoryEmpty = findViewById(R.id.tvCategoryEmpty)
        pbMain = findViewById(R.id.pbMain)
        rvTransactions = findViewById(R.id.rvTransactions)
        rvCategories = findViewById(R.id.rvCategories)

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

        refreshAccountBar()

        // All dashboard data comes from Room; it updates itself on any change.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                monthFlow.flatMapLatest { month -> repository.observeMonth(month) }
                    .collect { data ->
                        tvMonth.text = monthFlow.value.label()
                        bindData(data)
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
    }

    private fun bindData(data: MonthData) {
        tvIncome.text = data.income.formatMoney()
        tvExpense.text = data.expense.formatMoney()
        tvBalance.text = data.totalBalance.formatMoney()

        val categories = data.categories.map { it.toSummary() }
        categoryAdapter.submit(categories)
        tvCategoryEmpty.visibility = if (categories.isEmpty()) View.VISIBLE else View.GONE

        val items = data.transactions.groupedByDate()
        transactionAdapter.submit(items)
        layoutEmpty.visibility = if (items.isEmpty()) View.VISIBLE else View.GONE
        rvTransactions.visibility = if (items.isEmpty()) View.GONE else View.VISIBLE
        if (animateNextListBind && items.isNotEmpty()) {
            rvTransactions.scheduleLayoutAnimation()
            animateNextListBind = false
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

    // ---------- Delete ----------

    private fun confirmDelete(txn: TransactionEntity) {
        AlertDialog.Builder(this)
            .setTitle(R.string.delete_title)
            .setMessage(
                getString(R.string.delete_message, txn.category, txn.amount.formatMoney())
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
