package com.freshtrack.ocr.ui

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.room.withTransaction
import com.freshtrack.ocr.QuantityUnits
import com.freshtrack.ocr.InventoryScope
import com.freshtrack.ocr.data.InventoryRepository
import com.freshtrack.ocr.R
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.data.ShoppingItem
import com.freshtrack.ocr.sync.SyncManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.launch

class ShoppingListActivity : AppCompatActivity() {

    private lateinit var itemsContainer: LinearLayout
    private lateinit var emptyMessage: TextView
    private lateinit var filterContainer: LinearLayout

    private fun inventoryFor(item: ShoppingItem) = InventoryRepository(this, InventoryScope(requireNotNull(CurrentUserProvider.getUserId()), item.householdId))

    private var allItems: List<ShoppingItem> = emptyList()
    private var selectedFilter = Filter.ALL

    private enum class Filter {
        ALL, TO_BUY, PURCHASED
    }

    private val database by lazy {
        ProductDatabase.getDatabase(applicationContext)
    }

    private val shoppingDao by lazy {
        database.shoppingItemDao()
    }

    private val productDao by lazy {
        database.productDao()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_shopping_list)
        BottomNavigation.setup(this, R.id.navList)

        itemsContainer = findViewById(R.id.layoutShoppingItems)
        emptyMessage = findViewById(R.id.tvShoppingEmpty)

        filterContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }

        val addButton = findViewById<MaterialButton>(
            R.id.btnAddShoppingItem
        )

        val root = itemsContainer.parent as? android.widget.ScrollView
        val parent = root?.parent as? LinearLayout

        if (parent != null) {
            val scrollIndex = parent.indexOfChild(root)
            parent.addView(filterContainer, scrollIndex)
        }

        findViewById<TextView>(R.id.btnShoppingBack)
            .setOnClickListener {
                finish()
            }

        addButton.setOnClickListener {
            showAddItemDialog()
        }

        createFilterButtons()
        loadItems()
    }

    override fun onResume() {
        super.onResume()

        if (::itemsContainer.isInitialized) {
            loadItems()
            syncWithCloud()
        }
    }

    private fun syncWithCloud() {
        lifecycleScope.launch {
            val userId = CurrentUserProvider.getUserId()
            if (userId.isNullOrBlank()) return@launch

            val result = SyncManager.syncAll(applicationContext, userId)
            if (result.isSuccess) {
                loadItems()
            }
        }
    }

    private fun createFilterButtons() {
        filterContainer.removeAllViews()

        listOf(
            Filter.ALL to "All",
            Filter.TO_BUY to "To buy",
            Filter.PURCHASED to "Purchased"
        ).forEach { (filter, label) ->

            val button = MaterialButton(this).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                insetTop = 0
                insetBottom = 0

                layoutParams = LinearLayout.LayoutParams(
                    0,
                    dp(42),
                    1f
                ).apply {
                    marginEnd = dp(4)
                    marginStart = dp(4)
                }

                setOnClickListener {
                    selectedFilter = filter
                    createFilterButtons()
                    displayItems(allItems)
                }
            }

            if (selectedFilter == filter) {
                button.backgroundTintList = ColorStateList.valueOf(
                    getColor(R.color.green_primary)
                )
                button.setTextColor(getColor(R.color.on_primary))
            } else {
                button.backgroundTintList = ColorStateList.valueOf(
                    getColor(R.color.card_dark)
                )
                button.setTextColor(
                    getColor(R.color.green_primary)
                )
            }

            filterContainer.addView(button)
        }
    }

    private fun showAddItemDialog() {
        AddShoppingItemDialog.show(this) {
            loadItems()
            syncWithCloud()
        }
    }

    private fun loadItems() {
        InventoryScopePicker.bind(this, findViewById(R.id.btnInventoryScope)) { loadItems() }
        lifecycleScope.launch {
            try {
                val userId = CurrentUserProvider.getUserId()
                    ?: return@launch

                allItems = InventoryRepository(this@ShoppingListActivity).items()
                displayItems(allItems)

            } catch (exception: Exception) {
                showToast("Couldn't load shopping items")
            }
        }
    }

    private fun displayItems(items: List<ShoppingItem>) {
        itemsContainer.removeAllViews()

        val filteredItems = when (selectedFilter) {
            Filter.ALL -> items
            Filter.TO_BUY -> items.filter { !it.isPurchased }
            Filter.PURCHASED -> items.filter { it.isPurchased }
        }

        if (filteredItems.isEmpty()) {
            emptyMessage.text = when (selectedFilter) {
                Filter.ALL -> "Your shopping list is empty."
                Filter.TO_BUY -> "You've bought everything on your list."
                Filter.PURCHASED -> "No purchased items yet."
            }

            emptyMessage.visibility = View.VISIBLE
            itemsContainer.addView(emptyMessage)
            return
        }

        emptyMessage.visibility = View.GONE

        filteredItems.forEach { item ->
            itemsContainer.addView(createItemCard(item))
        }
    }

    private fun createItemCard(
        item: ShoppingItem
    ): MaterialCardView {

        val card = MaterialCardView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(10)
            }

            radius = dp(18).toFloat()
            cardElevation = dp(1).toFloat()

            setCardBackgroundColor(
                if (item.isPurchased) {
                    getColor(R.color.purchased_background)
                } else {
                    getColor(R.color.card_dark)
                }
            )

            strokeWidth = dp(1)
            strokeColor = getColor(R.color.border_light)
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(8), dp(8), dp(12), dp(8))
        }

        val checkbox = CheckBox(this).apply {
            isChecked = item.isPurchased

            buttonTintList = ColorStateList(
                arrayOf(
                    intArrayOf(android.R.attr.state_checked),
                    intArrayOf(-android.R.attr.state_checked)
                ),
                intArrayOf(
                    getColor(R.color.green_primary),
                    getColor(R.color.text_secondary)
                )
            )

            layoutParams = LinearLayout.LayoutParams(
                dp(48),
                dp(48)
            )
        }

        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(4), dp(4), dp(6), dp(4))
        }

        val name = TextView(this).apply {
            text = item.itemName
            textSize = 15f
            setTextColor(getColor(R.color.text_primary))

            if (item.isPurchased) {
                paint.isStrikeThruText = true
            }
        }

        val quantity = TextView(this).apply {
            text = "Quantity: ${QuantityUnits.format(item.quantity, item.quantityUnit)}"
            textSize = 12f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(3), 0, 0)
        }

        val status = TextView(this).apply {
            text = if (item.isPurchased) "Purchased" else ""
            textSize = 11f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.green_primary))
            visibility =
                if (item.isPurchased) View.VISIBLE else View.GONE
            setPadding(0, dp(3), 0, 0)
        }

        details.addView(name)
        details.addView(quantity)
        details.addView(status)

        val deleteButton = MaterialButton(this).apply {
            text = "Delete"
            isAllCaps = false

            setOnClickListener {
                AlertDialog.Builder(this@ShoppingListActivity)
                    .setTitle("Delete item?")
                    .setMessage(
                        "Remove ${item.itemName} from your shopping list?"
                    )
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Delete") { _, _ ->

                        lifecycleScope.launch {
                            try {
                                val userId = CurrentUserProvider.getUserId()
                                    ?: return@launch

                                inventoryFor(item).deleteItem(item.id)

                                loadItems()
                                syncWithCloud()

                            } catch (exception: Exception) {
                                showToast("Couldn't delete item")
                            }
                        }
                    }
                    .show()
            }
        }

        var suppressCheckChange = false
        val resetCheckboxState = {
            suppressCheckChange = true
            checkbox.isChecked = item.isPurchased
            suppressCheckChange = false
        }

        checkbox.setOnCheckedChangeListener { _, checked ->

            if (suppressCheckChange || checked == item.isPurchased) {
                return@setOnCheckedChangeListener
            }

            checkbox.isEnabled = false

            lifecycleScope.launch {
                try {
                    val userId = CurrentUserProvider.getUserId()
                        ?: run {
                            resetCheckboxState()
                            return@launch
                        }

                    val latest = inventoryFor(item).item(item.id)

                    if (latest == null) {
                        showToast("Shopping item no longer exists")
                        loadItems()
                        return@launch
                    }

                    if (!checked) {
                        shoppingDao.updateItem(
                            latest.copy(
                                isPurchased = false,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        loadItems()
                        syncWithCloud()
                        return@launch
                    }

                    if (latest.inventoryTransferred) {
                        shoppingDao.updateItem(
                            latest.copy(
                                isPurchased = true,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                        loadItems()
                        syncWithCloud()
                        return@launch
                    }

                    showPurchaseChoiceDialog(latest, resetCheckboxState)

                } catch (exception: Exception) {
                    showToast("Couldn't update item")
                    resetCheckboxState()
                    loadItems()

                } finally {
                    checkbox.isEnabled = true
                }
            }
        }

        row.addView(checkbox)

        row.addView(
            details,
            LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.WRAP_CONTENT,
                1f
            )
        )

        row.addView(deleteButton)
        card.addView(row)

        return card
    }

    /** Optional inventory transfer prompt matching FreshTrack's rounded dialog style. */
    private fun showPurchaseChoiceDialog(
        item: ShoppingItem,
        onReset: () -> Unit
    ) {
        val wrapper = FrameLayout(this).apply {
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        val card = MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(6).toFloat()
            setCardBackgroundColor(getColor(R.color.card_dark))
            strokeWidth = dp(1)
            strokeColor = getColor(R.color.border_light)
        }

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(22), dp(22), dp(16))
        }

        val title = TextView(this).apply {
            text = "Add to Your Products?"
            textSize = 20f
            setTypeface(null, android.graphics.Typeface.BOLD)
            setTextColor(getColor(R.color.text_primary))
        }

        val message = TextView(this).apply {
            text = "Do you want to save '${item.itemName}' to your product inventory with an expiry date, or just mark it as purchased?"
            textSize = 14f
            setTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(10), 0, dp(20))
            setLineSpacing(dp(3).toFloat(), 1f)
        }

        val primaryActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        val btnJustPurchase = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = "Just purchase"
            isAllCaps = false
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            cornerRadius = dp(12)
            insetTop = 0
            insetBottom = 0
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.card_dark))
            setTextColor(getColor(R.color.green_primary))
            strokeColor = ColorStateList.valueOf(getColor(R.color.green_primary))
            strokeWidth = dp(1)
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(46),
                1f
            ).apply {
                marginEnd = dp(8)
            }
        }

        val btnTrackExpiry = MaterialButton(this).apply {
            text = "Track expiry"
            isAllCaps = false
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            cornerRadius = dp(12)
            insetTop = 0
            insetBottom = 0
            backgroundTintList = ColorStateList.valueOf(getColor(R.color.green_primary))
            setTextColor(getColor(R.color.on_primary))
            layoutParams = LinearLayout.LayoutParams(
                0,
                dp(46),
                1f
            ).apply {
                marginStart = dp(4)
            }
        }

        val btnCancel = MaterialButton(
            this,
            null,
            com.google.android.material.R.attr.materialButtonOutlinedStyle
        ).apply {
            text = "Cancel"
            isAllCaps = false
            textSize = 13f
            setTypeface(null, android.graphics.Typeface.BOLD)
            strokeWidth = 0
            backgroundTintList = ColorStateList.valueOf(Color.TRANSPARENT)
            setTextColor(getColor(R.color.text_secondary))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.END
                topMargin = dp(6)
            }
        }

        primaryActionsRow.addView(btnJustPurchase)
        primaryActionsRow.addView(btnTrackExpiry)

        content.addView(title)
        content.addView(message)
        content.addView(primaryActionsRow)
        content.addView(btnCancel)

        card.addView(content)
        wrapper.addView(card)

        val dialog = AlertDialog.Builder(this)
            .setView(wrapper)
            .create()

        var actionTaken = false

        btnJustPurchase.setOnClickListener {
            actionTaken = true
            dialog.dismiss()
            markPurchasedOnly(item, onReset)
        }

        btnTrackExpiry.setOnClickListener {
            actionTaken = true
            dialog.dismiss()
            showExpiryDatePicker(item, onReset)
        }

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        dialog.setOnDismissListener {
            if (!actionTaken) {
                onReset()
            }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun markPurchasedOnly(
        item: ShoppingItem,
        onReset: () -> Unit
    ) {
        lifecycleScope.launch {
            try {
                val userId = CurrentUserProvider.getUserId()
                    ?: throw IllegalStateException("Please log in again")

                val latest = inventoryFor(item).item(item.id)
                    ?: throw IllegalStateException("Shopping item no longer exists")

                shoppingDao.updateItem(
                    latest.copy(
                        isPurchased = true,
                        updatedAt = System.currentTimeMillis()
                    )
                )

                showToast("${latest.itemName} marked as purchased")
                loadItems()
                syncWithCloud()

            } catch (exception: Exception) {
                onReset()
                showToast("Couldn't update item. Please try again.")
                loadItems()
            }
        }
    }

    /** Green calendar picker, same look as Add Product. */
    private fun showExpiryDatePicker(
        item: ShoppingItem,
        onReset: () -> Unit
    ) {
        ExpiryDatePicker.show(
            context = this,
            title = "Expiry date for ${item.itemName}",
            initialText = null,
            onPicked = { expiryDate ->
                transferToInventory(
                    item = item,
                    expiryDate = expiryDate,
                    onReset = onReset
                )
            },
            onCancelled = {
                onReset()
            }
        )
    }

    private fun transferToInventory(
        item: ShoppingItem,
        expiryDate: String,
        onReset: () -> Unit
    ) {
        lifecycleScope.launch {
            try {
                val userId = CurrentUserProvider.getUserId()
                    ?: throw IllegalStateException("Please log in again")

                var mergedProductName: String? = null
                var mergedQuantityText: String? = null

                database.withTransaction {

                    val latest = inventoryFor(item).item(item.id) ?: throw IllegalStateException(
                        "Shopping item no longer exists"
                    )

                    if (!latest.inventoryTransferred) {
                        val cleanName = latest.itemName.trim().replace(Regex("\\s+"), " ")
                        val existingMatches = inventoryFor(latest).productMatches(cleanName)
                        val exactMatch = existingMatches.firstOrNull { existing ->
                            existing.expiryDate.trim().equals(expiryDate.trim(), ignoreCase = true) &&
                                    DuplicateProductHelper.combineQuantities(
                                        existingQty = existing.quantity,
                                        existingUnit = existing.quantityUnit,
                                        addedQty = latest.quantity,
                                        addedUnit = latest.quantityUnit
                                    ) != null
                        }

                        if (exactMatch != null) {
                            val combinedQty = DuplicateProductHelper.combineQuantities(
                                existingQty = exactMatch.quantity,
                                existingUnit = exactMatch.quantityUnit,
                                addedQty = latest.quantity,
                                addedUnit = latest.quantityUnit
                            ) ?: (exactMatch.quantity + latest.quantity)

                            val merged = exactMatch.copy(
                                quantity = combinedQty,
                                updatedAt = System.currentTimeMillis()
                            )
                            productDao.updateProduct(merged)
                            mergedProductName = merged.productName
                            mergedQuantityText = QuantityUnits.format(merged.quantity, merged.quantityUnit)
                        } else {
                            productDao.insertProduct(
                                Product(
                                    productName = cleanName,
                                    expiryDate = expiryDate,
                                    rawOcrText = "",
                                    category = latest.category,
                                    location = "",
                                    userId = userId,
                                    householdId = latest.householdId,
                                    quantity = latest.quantity,
                                    quantityUnit = latest.quantityUnit
                                )
                            )
                        }

                        shoppingDao.updateItem(
                            latest.copy(
                                isPurchased = true,
                                inventoryTransferred = true,
                                updatedAt = System.currentTimeMillis()
                            )
                        )

                    } else {
                        shoppingDao.updateItem(
                            latest.copy(
                                isPurchased = true,
                                updatedAt = System.currentTimeMillis()
                            )
                        )
                    }
                }

                if (mergedProductName != null && mergedQuantityText != null) {
                    showToast(
                        "Merged $mergedProductName into existing inventory ($mergedQuantityText)"
                    )
                } else {
                    showToast("${item.itemName} added to inventory")
                }
                loadItems()
                syncWithCloud()

            } catch (exception: Exception) {
                onReset()
                showToast(
                    "Couldn't transfer item. Please try again."
                )
                loadItems()
            }
        }
    }

    private fun showToast(message: String) {
        Toast.makeText(
            this,
            message,
            Toast.LENGTH_SHORT
        ).show()
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }
}
