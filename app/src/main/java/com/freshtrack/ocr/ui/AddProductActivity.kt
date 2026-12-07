package com.freshtrack.ocr.ui

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.ArrayAdapter
import android.widget.AutoCompleteTextView
import android.widget.ImageButton
import android.widget.LinearLayout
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
import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.CategorySuggester
import com.freshtrack.ocr.data.ProductCategories
import com.freshtrack.ocr.data.ProductDao
import com.freshtrack.ocr.data.ProductDatabase
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class AddProductActivity : AppCompatActivity() {

    private lateinit var etProductName: TextInputEditText
    private lateinit var etExpiryDate: TextInputEditText
    private lateinit var etLocation: TextInputEditText
    private lateinit var etQuantity: TextInputEditText
    private lateinit var actvUnit: AutoCompleteTextView
    private lateinit var actvCategory: AutoCompleteTextView
    private lateinit var actvSubCategory: AutoCompleteTextView
    private lateinit var productDao: ProductDao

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

        // When editing, show how many are in stock.
        productId?.let { editingId ->
            lifecycleScope.launch {
                val userId = CurrentUserProvider.getUserId() ?: return@launch
                val current = productDao.getProductById(editingId, userId) ?: return@launch
                etQuantity.setText(QuantityUnits.number(current.quantity))
                actvUnit.setText(QuantityUnits.labelFor(current.quantityUnit), false)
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

        findViewById<MaterialButton>(R.id.btnSaveProduct).setOnClickListener {
            saveProduct()
        }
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
        val productName = etProductName.text.toString().trim()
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

        lifecycleScope.launch {
            // Both new and edited products must belong to the signed-in user (or guest).
            val userId = CurrentUserProvider.getUserId()
            if (userId.isNullOrBlank()) {
                Toast.makeText(
                    this@AddProductActivity,
                    "Please log in again to save products.",
                    Toast.LENGTH_LONG
                ).show()
                return@launch
            }

            val existingId = productId

            if (existingId == null) {
                // Add a new product for the current user.
                val product = Product(
                    productName = productName,
                    expiryDate = expiryDate,
                    rawOcrText = "",
                    location = location,
                    category = category,
                    barcode = barcode,
                    imageUrl = imageUrl,
                    userId = userId,
                    quantity = quantity,
                    quantityUnit = unitCode
                )

                productDao.insertProduct(product)

                Toast.makeText(
                    this@AddProductActivity,
                    "Product saved successfully!",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                // Only allow editing a product owned by the current user.
                val existing = productDao.getProductById(existingId, userId)

                if (existing == null) {
                    Toast.makeText(
                        this@AddProductActivity,
                        "Product not found in your account.",
                        Toast.LENGTH_LONG
                    ).show()
                    return@launch
                }

                val updatedProduct = existing.copy(
                    productName = productName,
                    expiryDate = expiryDate,
                    location = location,
                    category = category,
                    quantity = quantity,
                    quantityUnit = unitCode,
                    updatedAt = System.currentTimeMillis()
                )

                productDao.updateProduct(updatedProduct)

                Toast.makeText(
                    this@AddProductActivity,
                    "Product updated successfully!",
                    Toast.LENGTH_SHORT
                ).show()
            }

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
}