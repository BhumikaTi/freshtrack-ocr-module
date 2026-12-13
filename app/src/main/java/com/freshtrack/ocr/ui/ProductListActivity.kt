package com.freshtrack.ocr.ui

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.freshtrack.ocr.R
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductCategories
import com.freshtrack.ocr.data.ProductDao
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.data.InventoryRepository
import com.freshtrack.ocr.auth.InventorySession
import com.freshtrack.ocr.sync.SyncManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

class ProductListActivity : AppCompatActivity() {

    private lateinit var productListContainer: LinearLayout
    private lateinit var productDao: ProductDao
    private lateinit var etSearchProducts: TextInputEditText
    private lateinit var actvFilterCategory: AutoCompleteTextView

    private var loadJob: Job? = null

    private var allProducts: List<Product> = emptyList()
    private var searchQuery = ""

    // "All" or a main category such as "Food".
    private var selectedCategory = "All"

    private val filterCategories by lazy {
        listOf("All") + ProductCategories.mains()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_product_list)
        BottomNavigation.setup(this, R.id.navProducts)

        productListContainer = findViewById(R.id.productListContainer)
        etSearchProducts = findViewById(R.id.etSearchProducts)
        actvFilterCategory = findViewById(R.id.activeFilterCategory)

        val database = ProductDatabase.getDatabase(this)
        productDao = database.productDao()

        setupCategoryFilter()
        setupSearch()

        findViewById<MaterialButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        findViewById<MaterialButton>(R.id.btnAddProduct).setOnClickListener {
            startActivity(Intent(this, AddProductActivity::class.java))
        }
    }

    private fun setupCategoryFilter() {
        val adapter = ArrayAdapter(
            this,
            R.layout.item_category_dropdown,
            filterCategories
        )

        actvFilterCategory.setAdapter(adapter)
        actvFilterCategory.setText("All", false)

        actvFilterCategory.setOnItemClickListener { _, _, position, _ ->
            selectedCategory = filterCategories[position]
            applySearchAndFilter()
        }
    }

    private fun setupSearch() {
        etSearchProducts.addTextChangedListener(
            object : TextWatcher {

                override fun beforeTextChanged(
                    s: CharSequence?,
                    start: Int,
                    count: Int,
                    after: Int
                ) {}

                override fun onTextChanged(
                    s: CharSequence?,
                    start: Int,
                    before: Int,
                    count: Int
                ) {
                    searchQuery = s.toString().trim()
                    applySearchAndFilter()
                }

                override fun afterTextChanged(s: android.text.Editable?) {}
            }
        )
    }

    override fun onResume() {
        super.onResume()

        if (::productListContainer.isInitialized) {
            loadProducts()
            syncWithCloud()
        }
    }

    private fun syncWithCloud() {
        lifecycleScope.launch {
            val userId = CurrentUserProvider.getUserId()
            if (userId.isNullOrBlank()) return@launch

            val result = SyncManager.syncAll(applicationContext, userId)
            if (result.isSuccess) {
                loadProducts()
            }
        }
    }

    private fun loadProducts() {
        InventoryScopePicker.bind(this, findViewById(R.id.btnInventoryScope)) { loadProducts() }
        loadJob?.cancel()

        loadJob = lifecycleScope.launch {
            val userId = CurrentUserProvider.getUserId()
                ?: return@launch

            try {
                allProducts = InventoryRepository(this@ProductListActivity).products()
                applySearchAndFilter()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                allProducts = emptyList()
                applySearchAndFilter()
                android.widget.Toast.makeText(this@ProductListActivity, "Couldn't load this inventory. Reopen the screen and try again.", android.widget.Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun applySearchAndFilter() {
        productListContainer.removeAllViews()

        if (allProducts.isEmpty()) {
            showEmptyMessage()
            return
        }

        val filteredProducts = allProducts.filter { product ->

            val matchesSearch = product.productName.contains(
                searchQuery,
                ignoreCase = true
            )

            // Filter by main category, so "Food" includes Food > Dairy, Food > Bakery, etc.
            val matchesCategory =
                selectedCategory == "All" ||
                        ProductCategories.main(product.category) == selectedCategory

            matchesSearch && matchesCategory
        }

        if (filteredProducts.isEmpty()) {
            showNoResultsMessage()
            return
        }

        val sortedProducts = filteredProducts.sortedBy {
            getExpirySortKey(ExpiryStatus.statusOf(it.expiryDate))
        }

        for (product in sortedProducts) {
            createProductCard(product)
        }
    }

    private fun getExpirySortKey(status: String): Long {
        return when {
            status == "Expired" -> Long.MIN_VALUE

            status == "Expires today" -> 0L

            status.startsWith("Expires soon") ||
                    status.startsWith("Fresh") -> {
                Regex("\\d+")
                    .find(status)
                    ?.value
                    ?.toLong()
                    ?: Long.MAX_VALUE
            }

            else -> Long.MAX_VALUE
        }
    }

    private fun showEmptyMessage() {
        val emptyText = TextView(this)

        emptyText.text = getString(R.string.products_empty)
        emptyText.textSize = 14f
        emptyText.gravity = Gravity.CENTER
        emptyText.setTextColor(getColor(R.color.text_secondary))
        emptyText.setPadding(0, dp(12), 0, dp(12))

        productListContainer.addView(emptyText)
    }

    private fun showNoResultsMessage() {
        val emptyText = TextView(this)

        emptyText.text = "No matching products found."
        emptyText.textSize = 14f
        emptyText.gravity = Gravity.CENTER
        emptyText.setTextColor(getColor(R.color.text_secondary))
        emptyText.setPadding(0, dp(20), 0, dp(20))

        productListContainer.addView(emptyText)
    }

    private fun createProductCard(product: Product) {
        val targetInventory = InventoryRepository(this)
        val card = MaterialCardView(this)

        card.setCardBackgroundColor(getColor(R.color.card_dark))
        card.radius = dp(12).toFloat()
        card.strokeWidth = dp(1)
        card.strokeColor = getColor(R.color.border_light)

        val cardLayout = LinearLayout(this)
        cardLayout.orientation = LinearLayout.VERTICAL
        cardLayout.setPadding(dp(12), dp(9), dp(12), dp(9))

        // Product name
        val nameText = TextView(this)
        nameText.text = product.productName
        nameText.textSize = 17f
        nameText.setTextColor(getColor(R.color.text_primary))

        // Category: "Food · Dairy"
        val categoryText = TextView(this)
        categoryText.text = ProductCategories.label(product.category)
        categoryText.textSize = 12f
        categoryText.setTextColor(getColor(R.color.text_secondary))

        val categoryParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        categoryParams.topMargin = dp(2)

        // Expiry date
        val expiryText = TextView(this)
        expiryText.text = getString(R.string.expires_label, product.expiryDate)
        expiryText.textSize = 13f
        expiryText.setTextColor(getColor(R.color.text_secondary))

        val expiryParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        expiryParams.topMargin = dp(2)

        // Expiry status
        val status = ExpiryStatus.statusOf(product.expiryDate)

        val statusText = TextView(this)
        statusText.text = status
        statusText.textSize = 12f

        when {
            status.startsWith("Expired") ||
                    status.startsWith("Expires today") -> {
                statusText.setTextColor(getColor(R.color.error_bright))
            }

            status.startsWith("Expires soon") -> {
                statusText.setTextColor(getColor(R.color.warning_amber))
            }

            status.startsWith("Fresh") -> {
                statusText.setTextColor(getColor(R.color.green_primary))
            }

            else -> {
                statusText.setTextColor(getColor(R.color.text_secondary))
            }
        }

        val statusParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        statusParams.topMargin = dp(1)

        // Button layout
        val buttonLayout = LinearLayout(this)
        buttonLayout.orientation = LinearLayout.HORIZONTAL
        buttonLayout.gravity = Gravity.CENTER_VERTICAL

        // Edit button
        val editButton = MaterialButton(this)
        editButton.text = getString(R.string.button_edit)
        editButton.textSize = 11f
        editButton.gravity = Gravity.CENTER
        editButton.setTextColor(getColor(R.color.green_primary))
        editButton.backgroundTintList = ColorStateList.valueOf(getColor(R.color.card_dark))
        editButton.strokeColor = ColorStateList.valueOf(getColor(R.color.border_light))
        editButton.minHeight = 0
        editButton.minWidth = 0
        editButton.insetTop = 0
        editButton.insetBottom = 0
        editButton.setPadding(0, 0, 0, 0)
        editButton.strokeWidth = dp(1)
        editButton.cornerRadius = dp(9)

        // Delete button
        val deleteButton = MaterialButton(this)
        deleteButton.text = getString(R.string.button_delete)
        deleteButton.textSize = 11f
        deleteButton.gravity = Gravity.CENTER
        deleteButton.setTextColor(getColor(R.color.green_primary))
        deleteButton.backgroundTintList = ColorStateList.valueOf(getColor(R.color.card_dark))
        deleteButton.strokeColor = ColorStateList.valueOf(getColor(R.color.border_light))
        deleteButton.minHeight = 0
        deleteButton.minWidth = 0
        deleteButton.insetTop = 0
        deleteButton.insetBottom = 0
        deleteButton.setPadding(0, 0, 0, 0)
        deleteButton.strokeWidth = dp(1)
        deleteButton.cornerRadius = dp(9)

        // Edit click
        editButton.setOnClickListener {
            val intent = Intent(this, AddProductActivity::class.java)

            intent.putExtra("productId", product.id)
            intent.putExtra("productName", product.productName)
            intent.putExtra("expiryDate", product.expiryDate)
            intent.putExtra("category", product.category)
            intent.putExtra("location", product.location)
            intent.putExtra("barcode", product.barcode)

            intent.putExtra(InventorySession.EXTRA_HOUSEHOLD_ID, product.householdId)
            startActivity(intent)
        }

        // Delete click: ask first, then soft delete so cloud syncs the deletion
        deleteButton.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Delete product?")
                .setMessage("Remove ${product.productName} from your products?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    lifecycleScope.launch {
                        val userId = CurrentUserProvider.getUserId()
                            ?: return@launch

                        try {
                            targetInventory.deleteProduct(product.id)
                            loadProducts()
                            syncWithCloud()
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            android.widget.Toast.makeText(this@ProductListActivity, "This product is no longer available in this inventory.", android.widget.Toast.LENGTH_LONG).show()
                            loadProducts()
                        }
                    }
                }
                .show()
        }

        // Button sizes
        val editParams = LinearLayout.LayoutParams(0, dp(34), 1f)
        editParams.setMargins(0, dp(5), dp(4), 0)

        val deleteParams = LinearLayout.LayoutParams(0, dp(34), 1f)
        deleteParams.setMargins(dp(4), dp(5), 0, 0)

        buttonLayout.addView(editButton, editParams)
        buttonLayout.addView(deleteButton, deleteParams)

        // Left: text. Right: product photo (only when this item has one).
        val textColumn = LinearLayout(this)
        textColumn.orientation = LinearLayout.VERTICAL

        textColumn.addView(nameText)
        textColumn.addView(categoryText, categoryParams)
        textColumn.addView(expiryText, expiryParams)

        if (com.freshtrack.ocr.QuantityUnits.showStock(product.quantity, product.quantityUnit)) {
            val qtyText = TextView(this)
            qtyText.text = "Qty: " + com.freshtrack.ocr.QuantityUnits.format(product.quantity, product.quantityUnit)
            qtyText.textSize = 13f
            qtyText.setTextColor(getColor(R.color.text_secondary))
            textColumn.addView(qtyText, expiryParams)
        }

        textColumn.addView(statusText, statusParams)

        val topRow = LinearLayout(this)
        topRow.orientation = LinearLayout.HORIZONTAL
        topRow.gravity = Gravity.CENTER_VERTICAL

        topRow.addView(
            textColumn,
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )

        val savedImageUrl = product.imageUrl

        if (!savedImageUrl.isNullOrBlank()) {
            val productImage = ImageView(this)

            productImage.scaleType = ImageView.ScaleType.FIT_CENTER
            productImage.contentDescription = product.productName

            val imageParams = LinearLayout.LayoutParams(dp(72), dp(72))
            imageParams.marginStart = dp(10)

            topRow.addView(productImage, imageParams)

            productImage.load(savedImageUrl) {
                crossfade(true)
                // A broken link should not leave an empty box in the card.
                listener(onError = { _, _ -> productImage.visibility = View.GONE })
            }
        }

        cardLayout.addView(topRow)
        cardLayout.addView(buttonLayout)

        card.addView(cardLayout)

        card.setOnClickListener {
            val intent = Intent(this, ProductDetailsActivity::class.java)
            intent.putExtra("productId", product.id)
            intent.putExtra(InventorySession.EXTRA_HOUSEHOLD_ID, product.householdId)
            startActivity(intent)
        }

        // Card spacing
        val cardParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT,
            LinearLayout.LayoutParams.WRAP_CONTENT
        )
        cardParams.setMargins(0, 0, 0, dp(7))

        productListContainer.addView(card, cardParams)
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    override fun onDestroy() {
        loadJob?.cancel()
        super.onDestroy()
    }
}
