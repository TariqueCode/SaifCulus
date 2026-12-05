package com.saif.hisab

import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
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
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.textfield.TextInputEditText
import com.saif.hisab.data.CategoryEntity
import com.saif.hisab.data.MonthData
import com.saif.hisab.data.SyncResult
import com.saif.hisab.data.TransactionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.YearMonth

/**
 * App shell: a toolbar, four tabs (Home / Transactions / Stats / Settings)
 * switched by the LiquidBottomBar, and the shared month state, Room
 * observation and cloud sync for all of them.
 */
class MainActivity : BaseActivity() {

    // Top bar (custom content inside the MaterialToolbar): sync button and
    // the profile avatar that opens the profile screen.
    private lateinit var btnSyncTop: View
    private lateinit var tvAvatarInitial: TextView
    private lateinit var ivAvatarGuest: ImageView
    private lateinit var ivAvatarPhoto: ImageView
    private lateinit var navBar: LiquidBottomBar

    // Tab containers
    private lateinit var swipeRefresh: SwipeRefreshLayout
    private lateinit var txnContainer: LinearLayout
    private lateinit var statsContainer: View
    private lateinit var settingsContainer: View

    // Home tab
    private lateinit var tvWelcome: TextView
    private lateinit var tvBalance: TextView
    private lateinit var tvIncome: TextView
    private lateinit var tvExpense: TextView
    private lateinit var tvMonth: TextView
    private lateinit var chartView: MonthlyChartView
    private lateinit var tvBudgetStatus: TextView
    private lateinit var pbBudget: LinearProgressIndicator
    private lateinit var btnBudgetAction: MaterialButton
    private lateinit var pbMain: ProgressBar

    // Transactions tab
    private lateinit var tvMonthTxn: TextView
    private lateinit var etSearch: TextInputEditText
    private lateinit var rvTransactions: RecyclerView
    private lateinit var layoutEmpty: LinearLayout
    private lateinit var tvEmptyText: TextView

    // Stats tab
    private lateinit var chartViewStats: MonthlyChartView
    private lateinit var rvCategories: RecyclerView
    private lateinit var tvCategoryEmpty: TextView

    // Settings tab
    private lateinit var tvSettingsName: TextView
    private lateinit var tvSettingsSync: TextView
    private lateinit var tvSettingsAvatarInitial: TextView
    private lateinit var ivSettingsAvatarGuest: ImageView
    private lateinit var ivSettingsAvatarPhoto: ImageView
    private lateinit var btnSettingsAccount: MaterialButton
    private lateinit var tvThemeName: TextView
    private lateinit var layoutSwatches: LinearLayout
    private lateinit var tvSettingsBudget: TextView
    private lateinit var switchPinLock: com.google.android.material.switchmaterial.SwitchMaterial
    private lateinit var tvPinStatus: TextView
    private lateinit var rowPinChange: View
    private lateinit var switchBiometric: com.google.android.material.switchmaterial.SwitchMaterial
    private lateinit var switchReminder: com.google.android.material.switchmaterial.SwitchMaterial
    private lateinit var tvCompareIncome: TextView
    private lateinit var tvCompareExpense: TextView
    private lateinit var tvBiometricHint: TextView

    // In-app updater (v3.2.17): progress dialog + completion receiver.
    private var updateProgressDialog: AlertDialog? = null
    private var updateProgressBar: LinearProgressIndicator? = null
    private var updateProgressText: TextView? = null
    private var updatePollJob: Job? = null
    private var updateInstallFiredForId: Long = UpdateDownloader.NO_DOWNLOAD_ID
    private var updateReceiverRegistered = false
    private val updateDownloadReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
            val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1L)
            if (id == -1L || id != Session.pendingDownloadId()) return
            onUpdateDownloadFinished(id)
        }
    }

    // File backup (Storage Access Framework): create-document for export,
    // open-document for restore. Registered before onCreate, as required.
    private val backupCreateLauncher =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json")
        ) { uri ->
            if (uri != null) writeBackupTo(uri)
        }
    private val backupOpenLauncher =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.OpenDocument()
        ) { uri ->
            if (uri != null) restoreBackupFrom(uri)
        }

    // Daily reminder: notification permission (Android 13+). Registered
    // before onCreate, as required.
    private val notificationPermissionLauncher =
        registerForActivityResult(
            androidx.activity.result.contract.ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) {
                Session.setReminderEnabled(true)
                DailyReminder.schedule(this)
            } else {
                Session.setReminderEnabled(false)
                Toast.makeText(this, R.string.reminder_permission_denied, Toast.LENGTH_LONG).show()
            }
            refreshReminderSwitch()
        }

    private val transactionAdapter = TransactionAdapter(
        onClick = { txn -> openEdit(txn) },
        onLongPress = { txn -> confirmDelete(txn) }
    )
    private val categoryAdapter = CategoryAdapter()

    private val monthFlow = MutableStateFlow(YearMonth.now())
    private var animateNextListBind = true
    private var syncJob: Job? = null
    private var currentTab = TAB_HOME

    /** Latest unfiltered month data (source for budget + exports). */
    private var currentData: MonthData = MonthData()
    private var prevData: MonthData = MonthData()
    private var searchQuery: String = ""

    /** Custom categories, kept current from Room (Settings management). */
    private var customCategories: List<CategoryEntity> = emptyList()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)


        // Top bar: sync icon button + profile avatar (→ profile screen).
        btnSyncTop = findViewById(R.id.btnSyncTop)
        tvAvatarInitial = findViewById(R.id.tvAvatarInitial)
        ivAvatarGuest = findViewById(R.id.ivAvatarGuest)
        ivAvatarPhoto = findViewById(R.id.ivAvatarPhoto)
        btnSyncTop.setOnClickListener { manualSync(showToast = true) }
        findViewById<View>(R.id.layoutAvatar).setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }
        applyThemeBand()

        navBar = findViewById(R.id.navBar)
        swipeRefresh = findViewById(R.id.swipeRefresh)
        txnContainer = findViewById(R.id.txnContainer)
        statsContainer = findViewById(R.id.statsContainer)
        settingsContainer = findViewById(R.id.settingsContainer)

        // Home
        tvWelcome = findViewById(R.id.tvWelcome)
        tvBalance = findViewById(R.id.tvBalance)
        tvIncome = findViewById(R.id.tvIncome)
        tvExpense = findViewById(R.id.tvExpense)
        tvMonth = findViewById(R.id.tvMonth)
        chartView = findViewById(R.id.chartView)
        tvBudgetStatus = findViewById(R.id.tvBudgetStatus)
        pbBudget = findViewById(R.id.pbBudget)
        btnBudgetAction = findViewById(R.id.btnBudgetAction)
        pbMain = findViewById(R.id.pbMain)

        // Transactions
        tvMonthTxn = findViewById(R.id.tvMonthTxn)
        etSearch = findViewById(R.id.etSearch)
        rvTransactions = findViewById(R.id.rvTransactions)
        layoutEmpty = findViewById(R.id.layoutEmpty)
        tvEmptyText = findViewById(R.id.tvEmptyText)

        // Stats
        chartViewStats = findViewById(R.id.chartViewStats)
        tvCompareIncome = findViewById(R.id.tvCompareIncome)
        tvCompareExpense = findViewById(R.id.tvCompareExpense)
        rvCategories = findViewById(R.id.rvCategories)
        tvCategoryEmpty = findViewById(R.id.tvCategoryEmpty)

        // Settings
        tvSettingsName = findViewById(R.id.tvSettingsName)
        tvSettingsSync = findViewById(R.id.tvSettingsSync)
        tvSettingsAvatarInitial = findViewById(R.id.tvSettingsAvatarInitial)
        ivSettingsAvatarGuest = findViewById(R.id.ivSettingsAvatarGuest)
        ivSettingsAvatarPhoto = findViewById(R.id.ivSettingsAvatarPhoto)
        btnSettingsAccount = findViewById(R.id.btnSettingsAccount)
        findViewById<View>(R.id.cardSettingsAccount).setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }
        tvThemeName = findViewById(R.id.tvThemeName)
        layoutSwatches = findViewById(R.id.layoutSwatches)
        tvSettingsBudget = findViewById(R.id.tvSettingsBudget)

        val btnPrev: Button = findViewById(R.id.btnPrevMonth)
        val btnNext: Button = findViewById(R.id.btnNextMonth)
        val btnPrevTxn: Button = findViewById(R.id.btnPrevMonthTxn)
        val btnNextTxn: Button = findViewById(R.id.btnNextMonthTxn)
        val btnExportCsv: MaterialButton = findViewById(R.id.btnExportCsv)
        val btnExportPdf: MaterialButton = findViewById(R.id.btnExportPdf)
        val rowBudget: LinearLayout = findViewById(R.id.rowBudget)
        val rowCategories: LinearLayout = findViewById(R.id.rowCategories)

        rvTransactions.layoutManager = LinearLayoutManager(this)
        rvTransactions.adapter = transactionAdapter

        rvCategories.layoutManager = LinearLayoutManager(this)
        rvCategories.adapter = categoryAdapter
        rvCategories.isNestedScrollingEnabled = false

        navBar.onTabSelected = { tab -> showTab(tab) }
        navBar.onAddClicked = {
            startActivity(Intent(this, AddTransactionActivity::class.java))
        }
        showTab(TAB_HOME)

        swipeRefresh.setColorSchemeColors(
            themeColor(com.google.android.material.R.attr.colorPrimary)
        )
        swipeRefresh.setOnRefreshListener {
            // Local data is always current; pull-to-refresh means "sync now".
            if (Session.isLoggedIn()) {
                manualSync(showToast = false)
            } else {
                swipeRefresh.isRefreshing = false
            }
        }

        val prevMonth = {
            animateNextListBind = true
            monthFlow.value = monthFlow.value.minusMonths(1)
        }
        val nextMonth = {
            animateNextListBind = true
            monthFlow.value = monthFlow.value.plusMonths(1)
        }
        btnPrev.setOnClickListener { prevMonth() }
        btnNext.setOnClickListener { nextMonth() }
        btnPrevTxn.setOnClickListener { prevMonth() }
        btnNextTxn.setOnClickListener { nextMonth() }

        btnBudgetAction.setOnClickListener { showBudgetDialog() }
        rowBudget.setOnClickListener { showBudgetDialog() }
        rowCategories.setOnClickListener { showCategoryTypeChooser() }
        btnExportCsv.setOnClickListener { exportStatement(pdf = false) }
        btnExportPdf.setOnClickListener { exportStatement(pdf = true) }

        btnSettingsAccount.setOnClickListener {
            if (Session.isLoggedIn()) {
                confirmLogout()
            } else {
                startActivity(
                    Intent(this, LoginActivity::class.java)
                        .putExtra(LoginActivity.EXTRA_FORCE_LOGIN, true)
                )
            }
        }

        etSearch.addTextChangedListener {
            searchQuery = it?.toString()?.trim().orEmpty()
            bindTransactions(currentData)
        }

        // Settings: PIN app lock + backup/restore + About
        switchPinLock = findViewById(R.id.switchPinLock)
        tvPinStatus = findViewById(R.id.tvPinStatus)
        rowPinChange = findViewById(R.id.rowPinChange)
        switchBiometric = findViewById(R.id.switchBiometric)
        switchReminder = findViewById(R.id.switchReminder)
        tvBiometricHint = findViewById(R.id.tvBiometricHint)
        findViewById<View>(R.id.rowAbout).setOnClickListener {
            startActivity(Intent(this, AboutActivity::class.java))
        }
        findViewById<View>(R.id.rowBackup).setOnClickListener { startBackupExport() }
        findViewById<View>(R.id.rowRestore).setOnClickListener {
            backupOpenLauncher.launch(arrayOf("application/json"))
        }
        setupPinControls()
        setupReminderControls()
        findViewById<View>(R.id.rowRecurring).setOnClickListener {
            startActivity(Intent(this, RecurringActivity::class.java))
        }

        setupSettingsControls()
        refreshAccountUI()

        // All tab data comes from Room; it updates itself on any change.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    monthFlow.flatMapLatest { month -> repository.observeMonth(month) }
                        .collect { data ->
                            val label = monthFlow.value.label()
                            tvMonth.text = label
                            tvMonthTxn.text = label
                            currentData = data
                            bindData(data)
                            bindCompare()
                        }
                }
                launch {
                    monthFlow.flatMapLatest { month -> repository.observeMonth(month.minusMonths(1)) }
                        .collect { data ->
                            prevData = data
                            bindCompare()
                        }
                }
                launch {
                    repository.observeChartData().collect { bars ->
                        chartView.bars = bars
                        chartViewStats.bars = bars
                    }
                }
                launch {
                    repository.observeCategories().collect { categories ->
                        customCategories = categories
                    }
                }
            }
        }

        // Sync on start (merges any guest data into the account).
        if (Session.isLoggedIn()) {
            manualSync(showToast = false)
        }

        // Recurring rules: add this month's entries whose day has arrived.
        lifecycleScope.launch { repository.generateDueRecurring() }

        // In-app update check (throttled to once per 24h, silent on failure).
        maybeCheckForUpdate()

        // In-app updater (v3.2.17): listen for download completion and
        // resume a download that finished while the app was closed.
        val updateFilter = IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(updateDownloadReceiver, updateFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("DEPRECATION")
            registerReceiver(updateDownloadReceiver, updateFilter)
        }
        updateReceiverRegistered = true
        resumePendingUpdateDownload()
    }

    override fun onResume() {
        super.onResume()
        refreshAccountUI()
        refreshBudget()
        // Biometric availability can change while away (enrolled in the
        // phone's system settings): keep the toggle state honest.
        refreshPinUI()
        // In-app updater: back from the unknown-sources settings screen?
        if (Session.pendingDownload() && UpdateDownloader.canInstall(this)) {
            val code = Session.pendingDownloadCode()
            val name = Session.pendingDownloadName()
            val url = Session.pendingDownloadUrl()
            Session.setPendingDownload(false)
            if (code > 0 && url.isNotEmpty()) beginInAppDownload(code, name, url)
        }
        if (Session.pendingInstall() && UpdateDownloader.canInstall(this)) {
            val code = Session.pendingDownloadCode()
            if (code > 0) UpdateDownloader.installApk(this, code)
        }
    }

    override fun onDestroy() {
        updatePollJob?.cancel()
        updateProgressDialog?.dismiss()
        if (updateReceiverRegistered) {
            runCatching { unregisterReceiver(updateDownloadReceiver) }
            updateReceiverRegistered = false
        }
        super.onDestroy()
    }

    // ---------- Tabs ----------

    private fun showTab(tab: Int) {
        currentTab = tab
        swipeRefresh.visibility = if (tab == TAB_HOME) View.VISIBLE else View.GONE
        txnContainer.visibility = if (tab == TAB_TRANSACTIONS) View.VISIBLE else View.GONE
        statsContainer.visibility = if (tab == TAB_STATS) View.VISIBLE else View.GONE
        settingsContainer.visibility = if (tab == TAB_SETTINGS) View.VISIBLE else View.GONE
        navBar.setSelected(tab, animate = true)
    }

    // ---------- Data binding ----------

    /** Stats: selected month vs the month before it (v3.2.10). */
    private fun bindCompare() {
        if (!::tvCompareIncome.isInitialized) return
        tvCompareIncome.text = compareLine(
            getString(R.string.type_income), currentData.income, prevData.income
        )
        tvCompareExpense.text = compareLine(
            getString(R.string.type_expense), currentData.expense, prevData.expense
        )
    }

    private fun compareLine(label: String, cur: Double, prev: Double): String {
        val change = when {
            prev <= 0.0 && cur > 0.0 -> getString(R.string.compare_new)
            prev <= 0.0 -> "—"
            else -> {
                val pct = (cur - prev) / prev * 100.0
                val arrow = when {
                    pct > 0.5 -> "▲"
                    pct < -0.5 -> "▼"
                    else -> "—"
                }
                "$arrow ${String.format(java.util.Locale.US, "%.0f", kotlin.math.abs(pct))}% " +
                    getString(R.string.compare_vs_last)
            }
        }
        return getString(R.string.compare_line, label, cur.formatMoney(), change)
    }

    private fun bindData(data: MonthData) {
        tvIncome.text = data.income.formatMoney()
        tvExpense.text = data.expense.formatMoney()
        tvBalance.text = data.totalBalance.formatMoney()

        val categories = data.categories.map { it.toSummary() }
        categoryAdapter.submit(categories)
        tvCategoryEmpty.visibility = if (categories.isEmpty()) View.VISIBLE else View.GONE

        bindTransactions(data)
        refreshBudget()
    }

    private fun bindTransactions(data: MonthData) {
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
    }

    // ---------- Budget ----------

    private fun refreshBudget() {
        val budget = Session.budget()
        if (budget <= 0.0) {
            tvBudgetStatus.text = getString(R.string.budget_not_set)
            tvBudgetStatus.setTextColor(
                ContextCompat.getColor(this, R.color.text_secondary)
            )
            tvSettingsBudget.text = getString(R.string.budget_not_set)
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
        tvSettingsBudget.text = progressText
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
                pbBudget.setIndicatorColor(
                    themeColor(com.google.android.material.R.attr.colorPrimary)
                )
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
        val builder = MaterialAlertDialogBuilder(this)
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

    // ---------- Custom categories (Settings shortcut) ----------

    private fun showCategoryTypeChooser() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.manage_categories)
            .setItems(
                arrayOf(
                    getString(R.string.type_income),
                    getString(R.string.type_expense)
                )
            ) { _, which ->
                showManageCategories(if (which == 0) "income" else "expense")
            }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun showManageCategories(type: String) {
        val mine = customCategories.filter { it.type == type }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.manage_categories)
            .setPositiveButton(R.string.add_category) { _, _ -> showAddCategory(type) }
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

    private fun showAddCategory(type: String) {
        val input = EditText(this).apply {
            hint = getString(R.string.category_name_hint)
            setSingleLine(true)
        }
        val padding = (20 * resources.displayMetrics.density).toInt()
        val container = FrameLayout(this).apply {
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
                        val added = repository.addCategory(name, type)
                        toast(
                            getString(
                                if (added) R.string.category_added else R.string.category_exists
                            )
                        )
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
        MaterialAlertDialogBuilder(this)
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

    // ---------- Settings controls ----------

    private fun setupSettingsControls() {
        // Language (বাংলা / English). Same programmatic-setup guard as the
        // login screen: the initial check() must never be recorded as a
        // user language choice (see LoginActivity and
        // BaseActivity.switchLanguage).
        val toggleLang: MaterialButtonToggleGroup = findViewById(R.id.toggleLangSettings)
        toggleLang.check(
            if (Session.isBengali()) R.id.btnLangBnS else R.id.btnLangEnS
        )
        var languageSetupDone = false
        toggleLang.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked && languageSetupDone) {
                switchLanguage(
                    if (checkedId == R.id.btnLangBnS) Session.LANG_BN else Session.LANG_EN
                )
            }
        }
        languageSetupDone = true

        // Mode (Device / Light / Dark) — separate from the color theme.
        val toggleMode: MaterialButtonToggleGroup = findViewById(R.id.toggleModeSettings)
        toggleMode.check(
            when (Session.themeMode()) {
                Session.THEME_LIGHT -> R.id.btnModeLight
                Session.THEME_DARK -> R.id.btnModeDark
                else -> R.id.btnModeDevice
            }
        )
        toggleMode.addOnButtonCheckedListener { _, checkedId, isChecked ->
            if (isChecked) {
                switchThemeMode(
                    when (checkedId) {
                        R.id.btnModeLight -> Session.THEME_LIGHT
                        R.id.btnModeDark -> Session.THEME_DARK
                        else -> Session.THEME_SYSTEM
                    }
                )
            }
        }

        buildSwatches()
    }

    private data class ThemeSwatch(val color: Int, val swatchRes: Int, val nameRes: Int)

    private val themeSwatches = listOf(
        ThemeSwatch(Session.COLOR_EMERALD, R.color.primary, R.string.theme_emerald),
        ThemeSwatch(Session.COLOR_RED, R.color.red_primary, R.string.theme_red),
        ThemeSwatch(Session.COLOR_BLUE, R.color.blue_primary, R.string.theme_blue),
        ThemeSwatch(Session.COLOR_GREEN, R.color.green_primary, R.string.theme_green),
        ThemeSwatch(Session.COLOR_YELLOW, R.color.yellow_primary, R.string.theme_yellow),
        ThemeSwatch(Session.COLOR_PINK, R.color.pink_primary, R.string.theme_pink),
        ThemeSwatch(Session.COLOR_PURPLE, R.color.purple_primary, R.string.theme_purple),
        ThemeSwatch(Session.COLOR_GLASS, R.color.glass_primary, R.string.theme_glass)
    )

    private fun buildSwatches() {
        layoutSwatches.removeAllViews()
        val selected = Session.colorTheme()
        for (swatch in themeSwatches) {
            val holder = FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(46), dp(46)).apply {
                    marginEnd = dp(8)
                }
                isClickable = true
                isFocusable = true
                contentDescription = getString(swatch.nameRes)
                setOnClickListener { switchColorTheme(swatch.color) }
            }
            val circle = View(this).apply {
                layoutParams = FrameLayout.LayoutParams(dp(38), dp(38), Gravity.CENTER)
                background = GradientDrawable().apply {
                    shape = GradientDrawable.OVAL
                    setColor(ContextCompat.getColor(this@MainActivity, swatch.swatchRes))
                }
            }
            holder.addView(circle)
            if (swatch.color == selected) {
                val ring = View(this).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(46), dp(46))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(Color.TRANSPARENT)
                        setStroke(
                            dp(2),
                            themeColor(com.google.android.material.R.attr.colorPrimary)
                        )
                    }
                }
                holder.addView(ring)
                val check = ImageView(this).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                    setImageResource(R.drawable.ic_check)
                    setColorFilter(
                        themeColor(com.google.android.material.R.attr.colorOnPrimary)
                    )
                    contentDescription = getString(R.string.cd_selected)
                }
                holder.addView(check)
                tvThemeName.text = getString(swatch.nameRes)
            }
            layoutSwatches.addView(holder)
        }
    }

    /**
     * Theme-driven top band (v3.2.14): the band gradient, the status bar
     * and the sync icon all take the ACTIVE color theme. Light mode gets a
     * pale tint of the theme with DARK status-bar icons; dark mode gets
     * the theme's deep shades with light icons — the status icons stay
     * clearly visible in both modes (the old fixed pale bar with white
     * icons was the invisible-status-icons bug).
     */
    private fun applyThemeBand() {
        val night = (resources.configuration.uiMode and
            android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
        val primary = themeColor(com.google.android.material.R.attr.colorPrimary)
        val container = themeColor(com.google.android.material.R.attr.colorPrimaryContainer)
        val status = ContextCompat.getColor(this, statusColorRes(Session.colorTheme()))
        val top: Int
        val stops: IntArray
        if (night) {
            top = status
            stops = intArrayOf(status, container, primary)
        } else {
            top = androidx.core.graphics.ColorUtils.blendARGB(primary, Color.WHITE, 0.88f)
            stops = intArrayOf(
                top, container,
                androidx.core.graphics.ColorUtils.blendARGB(primary, Color.WHITE, 0.45f)
            )
        }
        val gradient = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, stops)
        val line = GradientDrawable().apply { setColor(primary) }
        val band = android.graphics.drawable.LayerDrawable(arrayOf(gradient, line))
        band.setLayerGravity(1, android.view.Gravity.BOTTOM)
        band.setLayerSize(1, -1, dp(2))
        findViewById<View>(R.id.toolbar).background = band
        window.statusBarColor = top
        androidx.core.view.WindowInsetsControllerCompat(window, window.decorView)
            .isAppearanceLightStatusBars = !night
        (btnSyncTop as? android.widget.ImageButton)?.setColorFilter(
            if (night) Color.WHITE
            else themeColor(com.google.android.material.R.attr.colorOnPrimaryContainer)
        )
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    // ---------- PIN app lock (Settings) ----------

    /** Guards the PIN switch listener against refreshPinUI's programmatic syncs. */
    private var pinSwitchSyncing = false

    // ---------- Daily reminder ----------

    private fun setupReminderControls() {
        refreshReminderSwitch()
        switchReminder.setOnCheckedChangeListener { _, isChecked ->
            // Programmatic refreshes carry the stored value — ignore them.
            if (isChecked == Session.reminderEnabled()) {
                return@setOnCheckedChangeListener
            }
            if (isChecked) {
                if (Build.VERSION.SDK_INT >= 33 &&
                    checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    notificationPermissionLauncher.launch(
                        android.Manifest.permission.POST_NOTIFICATIONS
                    )
                } else {
                    Session.setReminderEnabled(true)
                    DailyReminder.schedule(this)
                }
            } else {
                Session.setReminderEnabled(false)
                DailyReminder.cancel(this)
            }
            refreshReminderSwitch()
        }
    }

    private fun refreshReminderSwitch() {
        if (::switchReminder.isInitialized) {
            switchReminder.isChecked = Session.reminderEnabled()
        }
    }

    private fun setupPinControls() {
        refreshPinUI()
        switchPinLock.setOnCheckedChangeListener { _, isChecked ->
            if (pinSwitchSyncing) return@setOnCheckedChangeListener
            if (isChecked) {
                if (Session.hasPin()) {
                    Session.setPinEnabled(true)
                    // The owner is here, in Settings: this session is proven.
                    AppLock.unlocked = true
                    refreshPinUI()
                } else {
                    // No PIN yet: turning the lock on means setting one first.
                    // refreshPinUI() (on cancel/failure) snaps the switch back.
                    showSetPinDialog(enableAfter = true)
                }
            } else {
                if (!Session.hasPin()) {
                    Session.setPinEnabled(false)
                    refreshPinUI()
                } else {
                    // Turning off requires proving knowledge of the current PIN.
                    showVerifyPinDialog(titleRes = R.string.app_lock_disable_title) {
                        Session.setPinEnabled(false)
                        refreshPinUI()
                    }
                }
            }
        }
        rowPinChange.setOnClickListener {
            showVerifyPinDialog(titleRes = R.string.app_lock_change) {
                showSetPinDialog(enableAfter = false)
            }
        }
        switchBiometric.setOnCheckedChangeListener { _, isChecked ->
            if (biometricSwitchSyncing) return@setOnCheckedChangeListener
            Session.setBiometricEnabled(isChecked)
            refreshBiometricUI()
        }
    }

    /** Guards the biometric switch listener against programmatic syncs. */
    private var biometricSwitchSyncing = false

    /** True when this device can actually authenticate a fingerprint/face. */
    private fun biometricsUsable(): Boolean {
        val authenticators = androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG or
            androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
        return androidx.biometric.BiometricManager.from(this)
            .canAuthenticate(authenticators) ==
            androidx.biometric.BiometricManager.BIOMETRIC_SUCCESS
    }

    /**
     * Biometric toggle availability: it only makes sense while the PIN lock
     * is ON, and only when the phone has an enrolled fingerprint/face.
     * Otherwise the switch is disabled and a short hint explains why.
     */
    private fun refreshBiometricUI() {
        val pinOn = Session.pinEnabled() && Session.hasPin()
        val usable = biometricsUsable()
        biometricSwitchSyncing = true
        switchBiometric.isChecked = pinOn && usable && Session.biometricEnabled()
        biometricSwitchSyncing = false
        switchBiometric.isEnabled = pinOn && usable
        when {
            !pinOn -> {
                tvBiometricHint.setText(R.string.biometric_hint_need_pin)
                tvBiometricHint.visibility = View.VISIBLE
            }
            !usable -> {
                tvBiometricHint.setText(R.string.biometric_hint_unavailable)
                tvBiometricHint.visibility = View.VISIBLE
            }
            else -> tvBiometricHint.visibility = View.GONE
        }
    }

    private fun refreshPinUI() {
        val enabled = Session.pinEnabled() && Session.hasPin()
        pinSwitchSyncing = true
        switchPinLock.isChecked = enabled
        pinSwitchSyncing = false
        tvPinStatus.text = getString(
            if (enabled) R.string.app_lock_on else R.string.app_lock_off
        )
        rowPinChange.visibility = if (Session.hasPin()) View.VISIBLE else View.GONE
        refreshBiometricUI()
    }

    /** Builds a vertical stack of numeric PIN fields inside a padded container. */
    private fun pinFieldContainer(vararg fields: EditText): FrameLayout {
        val padding = (20 * resources.displayMetrics.density).toInt()
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        for ((index, field) in fields.withIndex()) {
            field.layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { if (index > 0) topMargin = dp(10) }
            column.addView(field)
        }
        return FrameLayout(this).apply {
            setPadding(padding, padding / 2, padding, 0)
            addView(column)
        }
    }

    private fun newPinField(hintRes: Int): EditText = EditText(this).apply {
        hint = getString(hintRes)
        inputType = InputType.TYPE_CLASS_NUMBER or InputType.TYPE_NUMBER_VARIATION_PASSWORD
        setSingleLine(true)
    }

    private fun isValidPinFormat(pin: String): Boolean =
        pin.length in 4..6 && pin.all { it.isDigit() }

    /** Set-a-new-PIN dialog (enter + confirm). Used for first setup and change. */
    private fun showSetPinDialog(enableAfter: Boolean) {
        val fieldNew = newPinField(R.string.pin_new_hint)
        val fieldConfirm = newPinField(R.string.pin_confirm_hint)
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.pin_set_title)
            .setView(pinFieldContainer(fieldNew, fieldConfirm))
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val pin = fieldNew.text?.toString()?.trim().orEmpty()
                val confirm = fieldConfirm.text?.toString()?.trim().orEmpty()
                when {
                    !isValidPinFormat(pin) -> {
                        toast(getString(R.string.pin_invalid_format))
                        if (enableAfter) refreshPinUI()
                    }
                    pin != confirm -> {
                        toast(getString(R.string.pin_mismatch))
                        if (enableAfter) refreshPinUI()
                    }
                    else -> {
                        Session.setPin(pin)
                        if (enableAfter) Session.setPinEnabled(true)
                        // The user just proved knowledge of the PIN.
                        AppLock.unlocked = true
                        toast(getString(R.string.pin_saved))
                        refreshPinUI()
                    }
                }
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ -> refreshPinUI() }
            .setOnCancelListener { refreshPinUI() }
            .show()
    }

    /** Asks for the current PIN; runs [onVerified] only when it matches. */
    private fun showVerifyPinDialog(titleRes: Int, onVerified: () -> Unit) {
        val field = newPinField(R.string.pin_current_hint)
        MaterialAlertDialogBuilder(this)
            .setTitle(titleRes)
            .setView(pinFieldContainer(field))
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val pin = field.text?.toString()?.trim().orEmpty()
                if (Session.verifyPin(pin)) {
                    onVerified()
                } else {
                    toast(getString(R.string.lock_wrong_pin))
                    refreshPinUI()
                }
            }
            .setNegativeButton(R.string.btn_cancel) { _, _ -> refreshPinUI() }
            .setOnCancelListener { refreshPinUI() }
            .show()
    }

    // ---------- File backup & restore (Settings) ----------

    private fun startBackupExport() {
        val stamp = java.time.LocalDate.now()
            .format(java.time.format.DateTimeFormatter.ofPattern("yyyyMMdd"))
        try {
            backupCreateLauncher.launch("saifculus-backup-$stamp.json")
        } catch (e: Exception) {
            toast(getString(R.string.backup_failed))
        }
    }

    private fun writeBackupTo(uri: android.net.Uri) {
        lifecycleScope.launch {
            try {
                val json = withContext(Dispatchers.IO) { repository.buildBackupJson() }
                withContext(Dispatchers.IO) {
                    contentResolver.openOutputStream(uri, "wt")?.use { out ->
                        out.write(json.toString(2).toByteArray(Charsets.UTF_8))
                    } ?: throw java.io.IOException("no output stream")
                }
                toast(getString(R.string.backup_done))
            } catch (e: Exception) {
                toast(getString(R.string.backup_failed))
            }
        }
    }

    private fun restoreBackupFrom(uri: android.net.Uri) {
        lifecycleScope.launch {
            try {
                val text = withContext(Dispatchers.IO) {
                    contentResolver.openInputStream(uri)?.use { input ->
                        input.readBytes().toString(Charsets.UTF_8)
                    } ?: throw java.io.IOException("no input stream")
                }
                val root = org.json.JSONObject(text)
                val result = withContext(Dispatchers.IO) {
                    repository.restoreFromBackup(root)
                }
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(R.string.backup_restore_done_title)
                    .setMessage(
                        getString(
                            R.string.backup_restore_done_message,
                            result.transactions, result.categories
                        )
                    )
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            } catch (e: Exception) {
                MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(R.string.backup_restore_failed_title)
                    .setMessage(R.string.backup_restore_failed_message)
                    .setPositiveButton(android.R.string.ok, null)
                    .show()
            }
        }
    }

    // ---------- In-app update check ----------

    /**
     * Once per 24 hours, quietly asks the server for the latest version.
     * Any failure (offline, endpoint not deployed yet, bad body) is silent.
     * A newer version is offered at most once per version code; the app is
     * never blocked by the offer.
     */
    private fun maybeCheckForUpdate() {
        val now = System.currentTimeMillis()
        if (now - Session.lastUpdateCheck() < UPDATE_CHECK_INTERVAL_MS) return
        Session.setLastUpdateCheck(now)
        ApiClient.checkVersion { json ->
            if (json == null) return@checkVersion
            val code = json.optInt("code", 0)
            val name = json.optString("name", "")
            val url = json.optString("url", "")
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                val currentCode = try {
                    @Suppress("DEPRECATION")
                    packageManager.getPackageInfo(packageName, 0).versionCode
                } catch (e: Exception) {
                    0
                }
                if (code <= currentCode) return@runOnUiThread
                if (code == Session.dismissedUpdateCode()) return@runOnUiThread
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.update_title)
                    .setMessage(getString(R.string.update_message, name.ifEmpty { code.toString() }))
                    .setPositiveButton(R.string.update_download) { _, _ ->
                        Session.setDismissedUpdateCode(code)
                        beginInAppDownload(code, name, resolveApkUrl(json, url))
                    }
                    .setNegativeButton(R.string.update_later) { _, _ ->
                        Session.setDismissedUpdateCode(code)
                    }
                    .show()
            }
        }
    }

    // ---------- In-app updater (v3.2.17) ----------

    /** Direct APK link: version.php "apk" wins; else derive from the download page URL. */
    private fun resolveApkUrl(json: org.json.JSONObject, pageUrl: String): String {
        val apk = json.optString("apk", "")
        if (apk.startsWith("https://") || apk.startsWith("http://")) return apk
        val page = pageUrl.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?: UPDATE_FALLBACK_URL
        val base = page.trimEnd('/')
        return if (base.endsWith("/download")) "$base/saifculus.apk"
        else UpdateDownloader.DIRECT_APK_URL
    }

    /** Starts the in-app APK download (or the one-time permission flow). */
    private fun beginInAppDownload(code: Int, name: String, apkUrl: String) {
        if (!UpdateDownloader.canInstall(this)) {
            // Remember the request: on return from settings, onResume starts it.
            Session.setPendingDownloadRequest(code, name, apkUrl)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.update_allow_install_title)
                .setMessage(R.string.update_allow_install_message)
                .setPositiveButton(R.string.update_open_settings) { _, _ ->
                    UpdateDownloader.openUnknownSourcesSettings(this)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        val id = UpdateDownloader.startDownload(this, apkUrl, code, name)
        if (id == null) {
            // No DownloadManager on this device: fall back to the browser.
            openDownloadPage(apkUrl)
            return
        }
        updateInstallFiredForId = UpdateDownloader.NO_DOWNLOAD_ID
        showUpdateProgressDialog(code, name, id)
    }

    private fun openDownloadPage(apkUrl: String) {
        val target = apkUrl.takeIf { it.startsWith("https://") || it.startsWith("http://") }
            ?: UPDATE_FALLBACK_URL
        try {
            startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(target)))
        } catch (e: Exception) {
            Toast.makeText(this, R.string.update_download_failed, Toast.LENGTH_SHORT).show()
        }
    }

    private fun showUpdateProgressDialog(code: Int, name: String, id: Long) {
        updatePollJob?.cancel()
        val progressBar = LinearProgressIndicator(this).apply {
            isIndeterminate = false
            max = 100
            progress = 0
        }
        val percentText = TextView(this).apply {
            text = getString(R.string.update_downloading_percent, 0)
            setPadding(0, 12, 0, 0)
        }
        val layout = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 24, 48, 8)
            addView(
                progressBar,
                LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                )
            )
            addView(percentText)
        }
        updateProgressBar = progressBar
        updateProgressText = percentText
        updateProgressDialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.update_downloading_title)
            .setMessage(name)
            .setView(layout)
            .setNegativeButton(android.R.string.cancel) { _, _ ->
                updatePollJob?.cancel()
                UpdateDownloader.cancelDownload(this, id)
                Toast.makeText(this, R.string.update_download_cancelled, Toast.LENGTH_SHORT).show()
            }
            // Back / tap-outside only hides this dialog — the download keeps
            // running (progress stays in the notification shade) and the
            // installer opens by itself when it finishes.
            .setCancelable(true)
            .setOnCancelListener { updatePollJob?.cancel() }
            .show()
        updatePollJob = lifecycleScope.launch {
            while (true) {
                val st = withContext(Dispatchers.IO) {
                    UpdateDownloader.queryStatus(this@MainActivity, id)
                }
                if (st == null) break
                if (st.progressPercent >= 0) {
                    updateProgressBar?.progress = st.progressPercent
                    updateProgressText?.text =
                        getString(R.string.update_downloading_percent, st.progressPercent)
                }
                if (st.isSuccessful) {
                    onUpdateDownloadFinished(id)
                    break
                }
                if (st.isFailed) {
                    updatePollJob?.cancel()
                    updateProgressDialog?.dismiss()
                    updateProgressDialog = null
                    Session.clearPendingDownload()
                    Toast.makeText(
                        this@MainActivity,
                        R.string.update_download_failed,
                        Toast.LENGTH_LONG
                    ).show()
                    break
                }
                delay(500)
            }
        }
    }

    /** Download finished (receiver or poller): dismiss progress, open the installer. */
    private fun onUpdateDownloadFinished(id: Long) {
        if (updateInstallFiredForId == id) return
        updateInstallFiredForId = id
        updatePollJob?.cancel()
        updateProgressDialog?.dismiss()
        updateProgressDialog = null
        val code = Session.pendingDownloadCode()
        if (code <= 0) return
        if (!UpdateDownloader.canInstall(this)) {
            // Permission still missing: ask once, install on return.
            Session.setPendingInstall(true)
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.update_allow_install_title)
                .setMessage(R.string.update_allow_install_message)
                .setPositiveButton(R.string.update_open_settings) { _, _ ->
                    UpdateDownloader.openUnknownSourcesSettings(this)
                }
                .setNegativeButton(android.R.string.cancel, null)
                .show()
            return
        }
        if (!UpdateDownloader.installApk(this, code)) {
            Session.clearPendingDownload()
            Toast.makeText(this, R.string.update_download_failed, Toast.LENGTH_LONG).show()
        }
    }

    /** A download that finished while the app was closed: offer the install now. */
    private fun resumePendingUpdateDownload() {
        val id = Session.pendingDownloadId()
        if (id == UpdateDownloader.NO_DOWNLOAD_ID) return
        val st = UpdateDownloader.queryStatus(this, id) ?: run {
            Session.clearPendingDownload()
            return
        }
        when {
            st.isSuccessful -> {
                val code = Session.pendingDownloadCode()
                val name = Session.pendingDownloadName()
                if (code <= 0) {
                    Session.clearPendingDownload()
                    return
                }
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.update_downloaded_title)
                    .setMessage(
                        getString(R.string.update_downloaded_message, name.ifEmpty { code.toString() })
                    )
                    .setPositiveButton(R.string.update_install_now) { _, _ ->
                        if (!UpdateDownloader.canInstall(this)) {
                            Session.setPendingInstall(true)
                            UpdateDownloader.openUnknownSourcesSettings(this)
                        } else {
                            UpdateDownloader.installApk(this, code)
                        }
                    }
                    .setNegativeButton(R.string.update_later) { _, _ ->
                        Session.clearPendingDownload()
                    }
                    .show()
            }
            st.isFailed -> {
                Session.clearPendingDownload()
                Toast.makeText(this, R.string.update_download_failed, Toast.LENGTH_LONG).show()
            }
            // Still downloading (e.g. the app was killed mid-download): show
            // the progress dialog again so the user sees it finish.
            else -> showUpdateProgressDialog(
                Session.pendingDownloadCode(), Session.pendingDownloadName(), id
            )
        }
    }

    // ---------- Account / sync ----------

    private fun refreshAccountUI() {
        if (Session.isLoggedIn()) {
            val name = Session.displayName().orEmpty()
            tvWelcome.text = getString(R.string.welcome_user, name)
            tvSettingsName.text = name
            btnSettingsAccount.text = getString(R.string.logout)
            btnSettingsAccount.setIconResource(R.drawable.ic_logout)
        } else {
            tvWelcome.text = getString(R.string.welcome_guest)
            tvSettingsName.text = getString(R.string.guest_mode)
            btnSettingsAccount.text = getString(R.string.btn_login)
            btnSettingsAccount.setIconResource(R.drawable.ic_login)
        }
        // Top bar state: sync is a signed-in-only action. Both avatars (top
        // bar + Settings account card) show the profile photo when one is
        // cached, else the initial letter, else the guest icon — one shared
        // helper binds all three layers.
        btnSyncTop.visibility = if (Session.isLoggedIn()) View.VISIBLE else View.GONE
        bindAvatarViews(ivAvatarPhoto, tvAvatarInitial, ivAvatarGuest)
        bindAvatarViews(ivSettingsAvatarPhoto, tvSettingsAvatarInitial, ivSettingsAvatarGuest)
        refreshSyncStatus()
    }

    private fun refreshSyncStatus() {
        if (!Session.isLoggedIn()) {
            tvSettingsSync.text = getString(R.string.sync_guest_hint)
            return
        }
        val last = Session.lastSync()
        tvSettingsSync.text = if (last != null) {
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
        tvSettingsSync.text = getString(R.string.syncing)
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
                    tvSettingsSync.text = getString(R.string.sync_offline)
                    if (showToast) toast(getString(R.string.sync_failed))
                }
                SyncResult.NotLoggedIn -> refreshSyncStatus()
            }
        }
    }

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.logout)
            .setMessage(R.string.logout_message)
            .setPositiveButton(R.string.logout) { _, _ -> logout() }
            .setNegativeButton(R.string.btn_cancel, null)
            .show()
    }

    private fun logout() {
        Session.clear()
        // The cached profile photo belongs to the account that just left.
        profileAvatarFile().delete()
        val intent = Intent(this, LoginActivity::class.java)
        intent.flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        startActivity(intent)
        finish()
    }

    private fun toast(msg: String) {
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    companion object {
        private const val TAB_HOME = 0
        private const val TAB_TRANSACTIONS = 1
        private const val TAB_STATS = 2
        private const val TAB_SETTINGS = 3

        /** Update check runs at most once per 24 hours. */
        private const val UPDATE_CHECK_INTERVAL_MS = 24 * 60 * 60 * 1000L

        /** Where the update dialog sends users when version.php gives no URL. */
        private const val UPDATE_FALLBACK_URL = "https://culus.saif.info.bd"
    }
}
