package com.saif.hisab

import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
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
    private var searchQuery: String = ""

    /** Custom categories, kept current from Room (Settings management). */
    private var customCategories: List<CategoryEntity> = emptyList()

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Permanent brand band: this screen's status bar always matches the
        // band's top color (themes keep status-bar icons light throughout),
        // so the band is seamless to the very top on every theme and mode.
        window.statusBarColor = Color.parseColor("#071633")

        // Top bar: sync icon button + profile avatar (→ profile screen).
        btnSyncTop = findViewById(R.id.btnSyncTop)
        tvAvatarInitial = findViewById(R.id.tvAvatarInitial)
        ivAvatarGuest = findViewById(R.id.ivAvatarGuest)
        ivAvatarPhoto = findViewById(R.id.ivAvatarPhoto)
        btnSyncTop.setOnClickListener { manualSync(showToast = true) }
        findViewById<View>(R.id.layoutAvatar).setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }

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
    }

    override fun onResume() {
        super.onResume()
        refreshAccountUI()
        refreshBudget()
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
        ThemeSwatch(Session.COLOR_PURPLE, R.color.purple_primary, R.string.theme_purple)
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

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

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
    }
}
