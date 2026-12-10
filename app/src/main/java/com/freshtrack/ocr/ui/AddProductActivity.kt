package com.freshtrack.ocr.ui

import android.app.AlertDialog
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.EditText
import android.widget.ImageButton
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.freshtrack.ocr.CategoryGuesser
import com.freshtrack.ocr.LocationGuesser
import com.freshtrack.ocr.QuantityUnits
import com.freshtrack.ocr.R
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.data.CategorySuggester
import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductCategories
import com.freshtrack.ocr.data.ProductDao
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.data.InventoryRepository
import com.freshtrack.ocr.auth.InventorySession
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AddProductActivity : AppCompatActivity() {
    private val inventory by lazy { InventoryRepository(this, InventorySession.fromIntent(this, intent)) }

    private data class ReminderOption(val label: String, val days: Int?, val isCustom: Boolean = false)

    private val reminderOptions = listOf(
        ReminderOption("Default (from Settings)", null),
        ReminderOption("Same day", 0),
        ReminderOption("1 day before", 1),
        ReminderOption("3 days before", 3),
        ReminderOption("1 week before", 7),
        ReminderOption("2 weeks before", 14),
        ReminderOption("1 month before", 30),
        ReminderOption("3 months before", 90),
        ReminderOption("Custom...", null, isCustom = true)
    )

    private lateinit var etProductName: TextInputEditText
    private lateinit var etExpiryDate: TextInputEditText
    private lateinit var etLocation: TextInputEditText
    private lateinit var etQuantity: TextInputEditText
    private lateinit var actvUnit: AutoCompleteTextView
    private lateinit var actvCategory: AutoCompleteTextView
    private lateinit var actvSubCategory: AutoCompleteTextView
    private lateinit var actvReminder: AutoCompleteTextView
    private lateinit var btnSaveProduct: MaterialButton
    private lateinit var productDao: ProductDao

    // Null = follow global Settings; non-null = custom days before expiry for this product.
    private var selectedReminderDays: Int? = null

    // Room product ID.
    // Null = adding a new product.
    // Non-null = editing an existing product.
    private var productId: Int? = null

    // marking to change in case of error(neko)
    private var barcode: String? = null
    private var imageUrl: String? = null

    // Reads the expiry date from a photo (camera or gallery).
    // The OCR screen sends the date back here, and it fills the expiry field.
    private val scanDateLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK) {
                val date = result.data
                    ?.getStringExtra(CropConfirmActivity.EXTRA_EXPIRY_DATE_RESULT)

                if (!date.isNullOrBlank()) {
                    etExpiryDate.setText(date)
                }
            }
        }

    private val pickDateImage =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri != null) {
                scanDateLauncher.launch(
                    Intent(this, CropConfirmActivity::class.java)
                        .putExtra(CropConfirmActivity.EXTRA_URI, uri.toString())
                        .putExtra(CropConfirmActivity.EXTRA_RETURN_DATE_ONLY, true)
                )
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setContentView(R.layout.activity_add_product)

        etProductName = findViewById(R.id.etProductName)
        etExpiryDate = findViewById(R.id.etExpiryDate)
        etLocation = findViewById(R.id.etLocation)
        etQuantity = findViewById(R.id.etQuantity)
        actvUnit = findViewById(R.id.actvUnit)
        actvUnit.setAdapter(ArrayAdapter(this, R.layout.item_category_dropdown, QuantityUnits.labels()))
        actvUnit.setText(QuantityUnits.labelFor(QuantityUnits.DEFAULT), false)
        actvCategory = findViewById(R.id.actvCategory)
        actvSubCategory = findViewById(R.id.actvSubCategory)
        actvReminder = findViewById(R.id.actvReminder)
        btnSaveProduct = findViewById(R.id.btnSaveProduct)

        setupReminderDropdown()

        // Expiry date is picked from the calendar, so don't open the keyboard here.
        etExpiryDate.showSoftInputOnFocus = false

        // Initialize Room database
        val database = ProductDatabase.getDatabase(this)
        productDao = database.productDao()

        // Marking in case error occur (neko/bhumika)
        productId = intent.getIntExtra("productId", -1).takeIf {
            it != -1
        }

        barcode = intent.getStringExtra("barcode")
        imageUrl = intent.getStringExtra("imageUrl")

        // Scan icons (camera, gallery) are always shown, for every way a product is added.
        findViewById<LinearLayout>(R.id.expiryScanIcons).visibility = View.VISIBLE

        // Keep typed dates from running underneath the two icons.
        etExpiryDate.setPaddingRelative(
            etExpiryDate.paddingStart,
            etExpiryDate.paddingTop,
            dp(104),
            etExpiryDate.paddingBottom
        )

        // Get existing product information when editing
        val existingProductName = intent.getStringExtra("productName")
        val existingExpiryDate = intent.getStringExtra("expiryDate")
        val existingLocation = intent.getStringExtra("location")
        val existingCategory = intent.getStringExtra("category")

        // Old values like "Dairy" and new values like "Food > Dairy" both work here.
        val (initialMain, initialSub) = ProductCategories.parse(existingCategory)
        setupCategoryDropdowns(initialMain, initialSub)

        if (!existingProductName.isNullOrBlank()) {
            etProductName.setText(existingProductName)
        }

        if (!existingExpiryDate.isNullOrBlank()) {
            etExpiryDate.setText(existingExpiryDate)
        }

        if (!existingLocation.isNullOrBlank()) {
            etLocation.setText(existingLocation)
        }

        // Suggest categories and storage locations for new products, without replacing manual choices.
        if (productId == null) {
            var suggestedLocation: String? = null
            var settingLocation = false
            var suggestedCategory: String? = null

            fun currentCategory(): String = ProductCategories.pathOf(
                actvCategory.text.toString().trim(),
                actvSubCategory.text.toString().trim()
            )

            fun autofillLocation() {
                val current = etLocation.text?.toString().orEmpty().trim()
                if (current.isNotEmpty() && current != suggestedLocation) return
                val main = actvCategory.text.toString().trim()
                val sub = actvSubCategory.text.toString().trim()
                // LocationGuesser uses flat categories: food/household subcategories or a non-food main.
                val locationCategory = if (main == "Food" || main == "Household") sub else main
                val guess = LocationGuesser.guess(etProductName.text?.toString(), locationCategory)
                settingLocation = true
                if (guess != null) {
                    etLocation.setText(guess)
                    suggestedLocation = guess
                } else if (current == suggestedLocation) {
                    etLocation.setText("")
                    suggestedLocation = null
                }
                settingLocation = false
            }

            var aiJob: Job? = null

            fun applyCategoryGuess(guess: String) {
                val current = currentCategory()
                if (current != ProductCategories.pathOf("Other", "Other") && current != suggestedCategory) return
                val (main, sub) = ProductCategories.parse(guess)
                actvCategory.setText(main, false)
                refreshSubCategories(main, sub)
                suggestedCategory = ProductCategories.pathOf(main, sub)
            }

            fun clearSuggestedCategory() {
                if (suggestedCategory == null || currentCategory() != suggestedCategory) return
                actvCategory.setText("Other", false)
                refreshSubCategories("Other", "Other")
                suggestedCategory = null
            }

            fun autofillCategory() {
                aiJob?.cancel()
                val name = etProductName.text?.toString().orEmpty()
                val local = CategoryGuesser.guess(name)
                if (local != null) {
                    applyCategoryGuess(local)
                    return
                }
                clearSuggestedCategory()
                autofillLocation()
                aiJob = lifecycleScope.launch {
                    delay(900)
                    val guess = CategorySuggester.suggest(applicationContext, name) ?: return@launch
                    if (etProductName.text?.toString() != name) return@launch
                    applyCategoryGuess(guess)
                    val place = etLocation.text?.toString().orEmpty().trim()
                    if (place.isEmpty() || place == suggestedLocation) autofillLocation()
                }
            }

            etProductName.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    autofillCategory()
                    autofillLocation()
                }
            })
            actvCategory.setOnItemClickListener { _, _, _, _ ->
                val main = actvCategory.text.toString().trim()
                refreshSubCategories(main, ProductCategories.subs(main).first())
                suggestedCategory = null
                autofillLocation()
            }
            actvSubCategory.setOnItemClickListener { _, _, _, _ ->
                suggestedCategory = null
                autofillLocation()
            }
            etLocation.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!settingLocation && s?.toString()?.trim() != suggestedLocation) suggestedLocation = null
                }
            })
            autofillCategory()
            autofillLocation()
        }

        // When editing, show stock, unit, and custom reminder setting.
        productId?.let { editingId ->
            launchSave {
                val current = inventory.product(editingId) ?: return@launchSave
                etQuantity.setText(QuantityUnits.number(current.quantity))
                actvUnit.setText(QuantityUnits.labelFor(current.quantityUnit), false)
                selectedReminderDays = current.reminderDaysBefore
                actvReminder.setText(formatReminderLabel(selectedReminderDays), false)
            }
        }

        findViewById<MaterialButton>(R.id.btnBack).setOnClickListener {
            finish()
        }

        etExpiryDate.setOnClickListener {
            showExpiryPicker()
        }

        findViewById<ImageButton>(R.id.btnExpiryCamera).setOnClickListener {
            scanDateLauncher.launch(
                Intent(this, CameraScanActivity::class.java)
                    .putExtra(CropConfirmActivity.EXTRA_RETURN_DATE_ONLY, true)
            )
        }

        findViewById<ImageButton>(R.id.btnExpiryGallery).setOnClickListener {
            pickDateImage.launch(
                PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
            )
        }

        findViewById<android.widget.TextView>(R.id.tvAddProductSubtitle).text =
            "Inventory: " + (inventory.scope.householdId?.let { com.freshtrack.ocr.auth.HouseholdSession.cached(this, inventory.scope.userId)?.name } ?: "Personal")

        btnSaveProduct.setOnClickListener {
            saveProduct()
        }
    }

    // ---------- REMINDER ----------

    private fun setupReminderDropdown() {
        val labels = reminderOptions.map { it.label }
        actvReminder.setAdapter(
            ArrayAdapter(this, R.layout.item_category_dropdown, labels)
        )
        actvReminder.setText(formatReminderLabel(selectedReminderDays), false)

        actvReminder.setOnItemClickListener { _, _, position, _ ->
            val option = reminderOptions[position]
            if (option.isCustom) {
                showCustomReminderDialog()
            } else {
                selectedReminderDays = option.days
                actvReminder.setText(formatReminderLabel(selectedReminderDays), false)
            }
        }
    }

    private fun showCustomReminderDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(8))
        }

        val prompt = TextView(this).apply {
            text = "Remind me how long before expiry?"
            textSize = 14f
            setTextColor(getColor(R.color.text_secondary))
        }

        val numberInput = EditText(this).apply {
            hint = "e.g. 2"
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            textSize = 16f
            setTextColor(getColor(R.color.text_primary))
            setHintTextColor(getColor(R.color.text_secondary))
            setPadding(0, dp(12), 0, dp(12))
        }

        val radioTint = ColorStateList.valueOf(getColor(R.color.green_primary))

        val rbDays = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Days before"
            setTextColor(getColor(R.color.text_primary))
            buttonTintList = radioTint
        }
        val rbWeeks = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Weeks before"
            setTextColor(getColor(R.color.text_primary))
            buttonTintList = radioTint
        }
        val rbMonths = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Months before"
            setTextColor(getColor(R.color.text_primary))
            buttonTintList = radioTint
        }

        val unitGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(0, dp(8), 0, 0)
            addView(rbDays)
            addView(rbWeeks)
            addView(rbMonths)
            check(rbMonths.id)
        }

        container.addView(prompt)
        container.addView(numberInput)
        container.addView(unitGroup)

        val dialog = AlertDialog.Builder(this)
            .setTitle("Custom reminder")
            .setView(container)
            .setNegativeButton("Cancel") { _, _ ->
                actvReminder.setText(formatReminderLabel(selectedReminderDays), false)
            }
            .setPositiveButton("Set", null)
            .setOnCancelListener {
                actvReminder.setText(formatReminderLabel(selectedReminderDays), false)
            }
            .create()

        dialog.setOnShowListener {
            dialog.window?.setBackgroundDrawableResource(R.color.card_dark)
            dialog.getButton(AlertDialog.BUTTON_NEGATIVE)
                .setTextColor(getColor(R.color.green_primary))
            val setButton = dialog.getButton(AlertDialog.BUTTON_POSITIVE)
            setButton.setTextColor(getColor(R.color.green_primary))

            setButton.setOnClickListener {
                val amount = numberInput.text.toString().trim().toIntOrNull()
                if (amount == null || amount < 1) {
                    numberInput.error = "Enter a number of at least 1"
                    return@setOnClickListener
                }

                val multiplier = when (unitGroup.checkedRadioButtonId) {
                    rbWeeks.id -> 7
                    rbMonths.id -> 30
                    else -> 1
                }

                val totalDays = amount.toLong() * multiplier
                if (totalDays > 3650L) {
                    numberInput.error = "Maximum reminder is 10 years"
                    return@setOnClickListener
                }

                selectedReminderDays = totalDays.toInt()
                actvReminder.setText(formatReminderLabel(selectedReminderDays), false)
                dialog.dismiss()
            }
        }

        dialog.show()
    }

    private fun formatReminderLabel(days: Int?): String = when {
        days == null -> "Default (from Settings)"
        days == 0 -> "Same day"
        days == 1 -> "1 day before"
        days >= 365 && days % 365 == 0 -> {
            val years = days / 365
            if (years == 1) "1 year before" else "$years years before"
        }
        days >= 30 && days % 30 == 0 -> {
            val months = days / 30
            if (months == 1) "1 month before" else "$months months before"
        }
        days >= 7 && days % 7 == 0 -> {
            val weeks = days / 7
            if (weeks == 1) "1 week before" else "$weeks weeks before"
        }
        else -> "$days days before"
    }

    // ---------- CATEGORY ----------

    private fun setupCategoryDropdowns(initialMain: String, initialSub: String) {
        val mains = ProductCategories.mains()

        actvCategory.setAdapter(ArrayAdapter(this, R.layout.item_category_dropdown, mains))
        actvCategory.setText(initialMain, false)
        refreshSubCategories(initialMain, initialSub)

        actvCategory.setOnItemClickListener { _, _, position, _ ->
            val main = mains[position]
            // Pick the first subcategory automatically when the main category changes.
            refreshSubCategories(main, ProductCategories.subs(main).first())
        }
    }

    private fun refreshSubCategories(main: String, selectedSub: String) {
        val subs = ProductCategories.subs(main)

        actvSubCategory.setAdapter(ArrayAdapter(this, R.layout.item_category_dropdown, subs))
        actvSubCategory.setText(
            if (selectedSub in subs) selectedSub else subs.first(),
            false
        )
    }

    // ---------- EXPIRY ----------

    /** Shared green calendar with the typing box (same as Shopping List). */
    private fun showExpiryPicker() {
        val name = etProductName.text.toString().trim()

        ExpiryDatePicker.show(
            context = this,
            title = if (name.isNotEmpty()) "Expiry date for $name" else "Expiry date",
            initialText = etExpiryDate.text.toString().trim(),
            onPicked = { date ->
                etExpiryDate.setText(date)
                etExpiryDate.error = null
            }
        )
    }

    private fun dp(value: Int): Int {
        return (value * resources.displayMetrics.density).toInt()
    }

    // ---------- SAVE ----------

    private fun saveProduct() {
        val productName = etProductName.text.toString().trim().replace(Regex("\\s+"), " ")
        val expiryDate = etExpiryDate.text.toString().trim()
        val location = etLocation.text.toString().trim()

        val mainCategory = actvCategory.text.toString().trim()
        val subCategory = actvSubCategory.text.toString().trim()

        val quantity = QuantityUnits.parse(etQuantity.text.toString())
        val unitCode = QuantityUnits.codeFor(actvUnit.text.toString().trim())

        if (quantity == null) {
            etQuantity.error = "Enter a number above 0"
            return
        }

        if (mainCategory !in ProductCategories.mains()) {
            actvCategory.error = "Please select a valid category"
            return
        }

        if (subCategory !in ProductCategories.subs(mainCategory)) {
            actvSubCategory.error = "Please select a valid subcategory"
            return
        }

        if (productName.isEmpty()) {
            etProductName.error = "Enter product name"
            return
        }

        if (expiryDate.isEmpty()) {
            etExpiryDate.error = "Select expiry date"
            return
        }

        // Saved as "Food > Dairy".
        val category = ProductCategories.pathOf(mainCategory, subCategory)

        // Prevent accidental double-tap duplicates while saving.
        btnSaveProduct.isEnabled = false

        launchSave {
            // Both new and edited products must belong to the signed-in user (or guest).
            val userId = CurrentUserProvider.getUserId()
            if (userId.isNullOrBlank()) {
                btnSaveProduct.isEnabled = true
                Toast.makeText(
                    this@AddProductActivity,
                    "Please log in again to save products.",
                    Toast.LENGTH_LONG
                ).show()
                return@launchSave
            }

            inventory.requireAccess()
            val existingId = productId

            if (existingId == null) {
                val newProduct = Product(
                    productName = productName,
                    expiryDate = expiryDate,
                    rawOcrText = "",
                    location = location,
                    category = category,
                    barcode = barcode,
                    imageUrl = imageUrl,
                    userId = userId,
                    householdId = inventory.scope.householdId,
                    quantity = quantity,
                    quantityUnit = unitCode,
                    reminderDaysBefore = selectedReminderDays
                )

                inventory.requireAccess()
                val matches = inventory.productMatches(productName)

                if (matches.isNotEmpty()) {
                    DuplicateProductHelper.showDuplicateDialog(
                        context = this@AddProductActivity,
                        newExpiryDate = expiryDate,
                        newQuantityUnit = unitCode,
                        matches = matches,
                        onMerge = { existing ->
                            launchSave {
                                inventory.requireAccess()
                                val combinedQty = DuplicateProductHelper.combineQuantities(
                                    existingQty = existing.quantity,
                                    existingUnit = existing.quantityUnit,
                                    addedQty = newProduct.quantity,
                                    addedUnit = newProduct.quantityUnit
                                ) ?: (existing.quantity + newProduct.quantity)

                                val merged = existing.copy(
                                    quantity = combinedQty,
                                    reminderDaysBefore = newProduct.reminderDaysBefore
                                        ?: existing.reminderDaysBefore,
                                    updatedAt = System.currentTimeMillis()
                                )
                                productDao.updateProduct(merged)
                                val qtyText = QuantityUnits.format(merged.quantity, merged.quantityUnit)
                                Toast.makeText(
                                    this@AddProductActivity,
                                    "Updated ${merged.productName} quantity to $qtyText",
                                    Toast.LENGTH_SHORT
                                ).show()
                                finishAndOpenProductList()
                            }
                        },
                        onSaveSeparate = {
                            launchSave {
                                productDao.insertProduct(newProduct)
                                Toast.makeText(
                                    this@AddProductActivity,
                                    "Product saved successfully!",
                                    Toast.LENGTH_SHORT
                                ).show()
                                finishAndOpenProductList()
                            }
                        },
                        onCancel = {
                            btnSaveProduct.isEnabled = true
                        }
                    )
                    return@launchSave
                }

                productDao.insertProduct(newProduct)
                Toast.makeText(
                    this@AddProductActivity,
                    "Product saved successfully!",
                    Toast.LENGTH_SHORT
                ).show()
                finishAndOpenProductList()
            } else {
                // Only allow editing a product owned by the current user.
                val existing = inventory.product(existingId)

                if (existing == null) {
                    btnSaveProduct.isEnabled = true
                    Toast.makeText(
                        this@AddProductActivity,
                        "Product not found in your account.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launchSave
                }

                val updatedProduct = existing.copy(
                    productName = productName,
                    expiryDate = expiryDate,
                    location = location,
                    category = category,
                    quantity = quantity,
                    quantityUnit = unitCode,
                    reminderDaysBefore = selectedReminderDays,
                    updatedAt = System.currentTimeMillis()
                )

                productDao.updateProduct(updatedProduct)
                Toast.makeText(
                    this@AddProductActivity,
                    "Product updated successfully!",
                    Toast.LENGTH_SHORT
                ).show()
                finishAndOpenProductList()
            }
        }
    }

    private fun launchSave(action: suspend () -> Unit) {
        lifecycleScope.launch {
            try {
                inventory.requireAccess()
                action()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) {
                btnSaveProduct.isEnabled = true
                Toast.makeText(this@AddProductActivity, "Couldn't save in this inventory. Reopen the screen and try again.", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun finishAndOpenProductList() {
        InventorySession.select(this, inventory.scope.householdId)
        // Return to Product List (its onResume will sync this change to Supabase).
        val intent = Intent(
            this@AddProductActivity,
            ProductListActivity::class.java
        )
        intent.flags =
            Intent.FLAG_ACTIVITY_CLEAR_TOP or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP

        startActivity(intent)
        setResult(RESULT_OK)
        finish()
    }
}
