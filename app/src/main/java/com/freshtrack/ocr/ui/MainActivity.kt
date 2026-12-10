package com.freshtrack.ocr.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.lifecycle.lifecycleScope
import com.freshtrack.ocr.AppTheme
import com.freshtrack.ocr.HomeExpiryFilter
import com.freshtrack.ocr.HomeExpiryItem
import com.freshtrack.ocr.HomeExpiryOverview
import com.freshtrack.ocr.R
import com.freshtrack.ocr.ReminderSettings
import com.freshtrack.ocr.auth.InventorySession
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.data.InventoryRepository
import com.freshtrack.ocr.sync.SyncManager
import com.freshtrack.ocr.sync.SyncWorker
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.NumberFormat

class MainActivity : AppCompatActivity() {

    companion object {
        private const val NOTIFICATION_PERMISSION_REQUEST_CODE = 1001
        private const val SAVED_EXPIRY_FILTER = "home_expiry_filter"
    }

    private lateinit var useFirstContainer: LinearLayout
    private lateinit var useFirstEmpty: TextView
    private lateinit var overviewCards: Map<HomeExpiryFilter, MaterialCardView>
    private var selectedFilter = HomeExpiryFilter.USE_FIRST
    private var overview = HomeExpiryOverview.from(emptyList())
    private var hasProducts = false
    private var dashboardMessage: Int? = null
    private var dashboardJob: Job? = null
    private var syncJob: Job? = null

    private val database by lazy {
        ProductDatabase.getDatabase(applicationContext)
    }

    private val pickHomeProductPhoto =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                startActivity(
                    Intent(this, CropConfirmActivity::class.java)
                        .putExtra(CropConfirmActivity.EXTRA_URI, uri.toString())
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        AppCompatDelegate.setApplicationLocales(
            LocaleListCompat.forLanguageTags("en")
        )

        WindowCompat.setDecorFitsSystemWindows(window, false)
        setContentView(R.layout.activity_main)
        setupSystemBarInsets()

        useFirstContainer = findViewById(R.id.layoutUseFirst)
        useFirstEmpty = findViewById(R.id.tvUseFirstEmpty)
        selectedFilter = HomeExpiryFilter.entries.firstOrNull {
            it.name == savedInstanceState?.getString(SAVED_EXPIRY_FILTER)
        } ?: HomeExpiryFilter.USE_FIRST
        setupExpiryOverview()

        requestNotificationPermission()
        ReminderSettings.schedule(this)
        SyncWorker.schedulePeriodicSync(this)

        findViewById<MaterialButton>(R.id.btnHomeScan).setOnClickListener {
            startActivity(Intent(this, CameraScanActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnHomePhoto).setOnClickListener {
            pickHomeProductPhoto.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }
        findViewById<MaterialButton>(R.id.btnHomeType).setOnClickListener {
            startActivity(Intent(this, AddProductActivity::class.java))
        }
        findViewById<MaterialButton>(R.id.btnAskAi).setOnClickListener {
            startActivity(Intent(this, ChatActivity::class.java))
        }

        setupBottomNav()
    }

    override fun onResume() {
        super.onResume()
        if (::useFirstContainer.isInitialized) {
            loadDashboard()
            syncWithCloud()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString(SAVED_EXPIRY_FILTER, selectedFilter.name)
        super.onSaveInstanceState(outState)
    }

    private fun setupSystemBarInsets() {
        val root = findViewById<View>(R.id.homeRoot)
        val initialLeft = root.paddingLeft
        val initialTop = root.paddingTop
        val initialRight = root.paddingRight
        val initialBottom = root.paddingBottom

        // Keep the fixed nav and scrolling content clear of buttons, gestures and cutouts.
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val safeArea = insets.getInsets(
                WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout()
            )
            view.setPadding(
                initialLeft + safeArea.left,
                initialTop + safeArea.top,
                initialRight + safeArea.right,
                initialBottom + safeArea.bottom
            )
            insets
        }
        ViewCompat.requestApplyInsets(root)

        WindowCompat.getInsetsController(window, root).apply {
            isAppearanceLightStatusBars = !AppTheme.isDark(this@MainActivity)
            isAppearanceLightNavigationBars = !AppTheme.isDark(this@MainActivity)
        }
    }

    // ---------- BOTTOM NAV ----------

    private fun setupBottomNav() {
        findViewById<View>(R.id.navProducts).setOnClickListener {
            startActivity(Intent(this, ProductListActivity::class.java))
        }
        findViewById<View>(R.id.btnNavScan).setOnClickListener {
            startActivity(Intent(this, Barcodescanactivity::class.java))
        }
        findViewById<View>(R.id.navList).setOnClickListener {
            startActivity(Intent(this, ShoppingListActivity::class.java))
        }
        findViewById<View>(R.id.navProfile).setOnClickListener {
            startActivity(Intent(this, ProfileActivity::class.java))
        }
        setSelectedNav(R.id.navHome)
    }

    private fun setSelectedNav(selectedId: Int) {
        val navItems = listOf(R.id.navHome, R.id.navProducts, R.id.navList, R.id.navProfile)
        navItems.forEach { id ->
            val color = if (id == selectedId) {
                getColor(R.color.green_primary)
            } else {
                getColor(R.color.text_secondary)
            }
            val item = findViewById<LinearLayout>(id)
            (item.getChildAt(0) as ImageView).setColorFilter(color)
            (item.getChildAt(1) as TextView).setTextColor(color)
        }
    }

    // ---------- EXPIRY OVERVIEW ----------

    private fun setupExpiryOverview() {
        overviewCards = mapOf(
            HomeExpiryFilter.TODAY to findViewById(R.id.cardExpiryToday),
            HomeExpiryFilter.NEXT_SEVEN_DAYS to findViewById(R.id.cardExpiryWeek),
            HomeExpiryFilter.EXPIRED to findViewById(R.id.cardExpiryExpired)
        )

        fun configure(filter: HomeExpiryFilter, label: Int, color: Int, textColor: Int, icon: Int) {
            val card = overviewCards.getValue(filter)
            card.setCardBackgroundColor(getColor(color))
            card.findViewById<TextView>(R.id.tvExpiryStatLabel).setText(label)
            card.findViewById<TextView>(R.id.tvExpiryStatLabel).setTextColor(getColor(textColor))
            card.findViewById<TextView>(R.id.tvExpiryStatCount).setTextColor(getColor(textColor))
            card.findViewById<ImageView>(R.id.ivExpiryStatIcon).setImageResource(icon)
            card.setOnClickListener {
                selectedFilter = if (selectedFilter == filter) HomeExpiryFilter.USE_FIRST else filter
                renderDashboard()
            }
        }
        configure(HomeExpiryFilter.TODAY, R.string.home_expiring_today,
            R.color.home_overview_today, R.color.home_overview_today_text, R.drawable.ic_home_today)
        configure(HomeExpiryFilter.NEXT_SEVEN_DAYS, R.string.home_next_seven_days,
            R.color.home_overview_week, R.color.home_overview_week_text, R.drawable.ic_home_calendar)
        configure(HomeExpiryFilter.EXPIRED, R.string.home_expired,
            R.color.home_overview_expired, R.color.home_overview_expired_text, R.drawable.ic_home_expired)

        findViewById<View>(R.id.btnResetExpiryFilter).setOnClickListener {
            selectedFilter = HomeExpiryFilter.USE_FIRST
            renderDashboard()
        }
    }

    private fun loadDashboard() {
        InventoryScopePicker.bind(this, findViewById(R.id.btnInventoryScope)) {
            selectedFilter = HomeExpiryFilter.USE_FIRST
            loadDashboard()
        }
        dashboardJob?.cancel()
        dashboardJob = lifecycleScope.launch {
            val userId = CurrentUserProvider.getUserId()
            if (userId.isNullOrBlank()) {
                overview = HomeExpiryOverview.from(emptyList())
                hasProducts = false
                dashboardMessage = R.string.home_login_for_overview
                renderDashboard()
                return@launch
            }
            try {
                val (newOverview, anyProducts) = withContext(Dispatchers.IO) {
                    val products = InventoryRepository(this@MainActivity).products()
                    HomeExpiryOverview.from(products) to products.any { it.quantity > 0.0 }
                }
                if (CurrentUserProvider.getUserId() != userId) return@launch
                overview = newOverview
                hasProducts = anyProducts
                dashboardMessage = null
                renderDashboard()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                overview = HomeExpiryOverview.from(emptyList())
                hasProducts = false
                dashboardMessage = R.string.home_load_failed
                renderDashboard()
            }
        }
    }

    private fun renderDashboard() {
        overviewCards.forEach { (filter, card) ->
            val count = when (filter) {
                HomeExpiryFilter.TODAY -> overview.expiringToday
                HomeExpiryFilter.NEXT_SEVEN_DAYS -> overview.nextSevenDays
                HomeExpiryFilter.EXPIRED -> overview.expired
                HomeExpiryFilter.USE_FIRST -> 0
            }
            val selected = selectedFilter == filter
            card.isSelected = selected
            card.strokeWidth = if (selected) dp(2) else 0
            ViewCompat.setStateDescription(card, if (selected) getString(R.string.home_filter_selected) else null)
            card.findViewById<TextView>(R.id.tvExpiryStatCount).text =
                NumberFormat.getIntegerInstance().format(count)
            val label = card.findViewById<TextView>(R.id.tvExpiryStatLabel).text
            card.contentDescription = getString(R.string.home_expiry_summary_accessibility, label, count)
        }

        val (title, hint) = when (selectedFilter) {
            HomeExpiryFilter.USE_FIRST -> R.string.home_use_first to R.string.home_use_first_hint
            HomeExpiryFilter.TODAY -> R.string.home_expiring_today to R.string.home_today_hint
            HomeExpiryFilter.NEXT_SEVEN_DAYS -> R.string.home_next_seven_days to R.string.home_week_hint
            HomeExpiryFilter.EXPIRED -> R.string.home_expired_products to R.string.home_expired_hint
        }
        findViewById<TextView>(R.id.tvUseFirstTitle).setText(title)
        findViewById<TextView>(R.id.tvUseFirstHint).setText(hint)
        findViewById<View>(R.id.btnResetExpiryFilter).visibility =
            if (selectedFilter == HomeExpiryFilter.USE_FIRST) View.GONE else View.VISIBLE
        findViewById<View>(R.id.ivUseFirstLeaf).visibility =
            if (selectedFilter == HomeExpiryFilter.USE_FIRST) View.VISIBLE else View.GONE

        useFirstContainer.removeAllViews()
        val items = overview.itemsFor(selectedFilter)
        if (items.isEmpty() || dashboardMessage != null) {
            val message = dashboardMessage ?: if (!hasProducts) R.string.home_no_products else when (selectedFilter) {
                HomeExpiryFilter.USE_FIRST -> R.string.home_no_use_first
                HomeExpiryFilter.TODAY -> R.string.home_no_expiring_today
                HomeExpiryFilter.NEXT_SEVEN_DAYS -> R.string.home_no_expiring_week
                HomeExpiryFilter.EXPIRED -> R.string.home_no_expired
            }
            useFirstEmpty.setText(message)
            useFirstContainer.addView(useFirstEmpty)
            return
        }

        items.forEachIndexed { index, item ->
            if (index > 0) {
                useFirstContainer.addView(View(this).apply {
                    setBackgroundColor(getColor(R.color.border_light))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT, dp(1)
                    ).apply { marginStart = dp(14); marginEnd = dp(14) }
                })
            }
            useFirstContainer.addView(createExpiryRow(item))
        }
    }

    private fun createExpiryRow(item: HomeExpiryItem): View {
        val row = layoutInflater.inflate(R.layout.item_home_expiry, useFirstContainer, false)
        row.findViewById<TextView>(R.id.tvHomeProductName).text = item.product.productName
        val label = when (item.daysLeft) {
            0 -> getString(R.string.home_expiry_today)
            1 -> getString(R.string.home_expiry_tomorrow)
            -1 -> getString(R.string.home_expired_yesterday)
            else -> if (item.daysLeft < 0) {
                resources.getQuantityString(R.plurals.home_expired_days_ago, -item.daysLeft, -item.daysLeft)
            } else {
                resources.getQuantityString(R.plurals.home_expiry_in_days, item.daysLeft, item.daysLeft)
            }
        }
        row.findViewById<TextView>(R.id.tvHomeProductExpiry).apply {
            text = label
            setTextColor(getColor(when {
                item.daysLeft < 0 -> R.color.home_expired_text
                item.daysLeft == 0 -> R.color.home_overview_today_text
                else -> R.color.home_overview_week_text
            }))
            background = GradientDrawable().apply {
                cornerRadius = dp(8).toFloat()
                setColor(getColor(when {
                    item.daysLeft < 0 -> R.color.home_overview_expired
                    item.daysLeft == 0 -> R.color.home_overview_today
                    else -> R.color.home_overview_week
                }))
            }
        }
        row.contentDescription = getString(
            R.string.home_expiry_row_accessibility, item.product.productName, label
        )
        row.setOnClickListener { openDetails(item.product) }
        return row
    }

    private fun openDetails(product: Product) {
        startActivity(
            Intent(this, ProductDetailsActivity::class.java)
                .putExtra(InventorySession.EXTRA_HOUSEHOLD_ID, product.householdId)
                .putExtra("productId", product.id)
        )
    }

    // ---------- CLOUD SYNC ----------

    private fun syncWithCloud() {
        if (syncJob?.isActive == true) return
        syncJob = lifecycleScope.launch {
            val userId = CurrentUserProvider.getUserId()
            if (userId.isNullOrBlank()) return@launch

            val result = SyncManager.syncAll(applicationContext, userId)
            if (CurrentUserProvider.getUserId() != userId) return@launch
            if (result.isSuccess) {
                loadDashboard()
            } else {
                SyncWorker.enqueueOneTimeSync(applicationContext)
            }
        }
    }

    // ---------- NOTIFICATIONS ----------

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()

    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            ActivityCompat.requestPermissions(
                this,
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                NOTIFICATION_PERMISSION_REQUEST_CODE
            )
        }
    }
}
