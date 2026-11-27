package com.freshtrack.ocr.ui

import android.content.Intent
import android.os.Bundle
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
import com.freshtrack.ocr.R
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductDao
import com.freshtrack.ocr.data.ProductDatabase
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.launch

class AddProductActivity : AppCompatActivity() {

    private lateinit var etProductName: TextInputEditText
    private lateinit var etExpiryDate: TextInputEditText
    private lateinit var etLocation: TextInputEditText
    private lateinit var etQuantity: TextInputEditText
    private lateinit var actvCategory: AutoCompleteTextView
    private lateinit var productDao: ProductDao

    private val categories = listOf(
        "Fruits & Vegetables",
        "Dairy",
        "Meat & Seafood",
        "Bakery",
        "Beverages",
        "Snacks",
        "Pantry",
        "Personal Care",
        "Cleaning Supplies",
        "Pet Supplies",
        "Cosmetics",
        "Medicines",
        "Other"
    )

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
        actvCategory = findViewById(R.id.actvCategory)

        // Expiry date is picked from the calendar, so don't open the keyboard here.
        etExpiryDate.showSoftInputOnFocus = false

        // Set up category dropdown
        val categoryAdapter = ArrayAdapter(
            this,
            R.layout.item_category_dropdown,
            categories
        )

        actvCategory.setAdapter(categoryAdapter)
        actvCategory.setText("Other", false)

        // Initialize Room database
        val database = ProductDatabase.getDatabase(this)
        productDao = database.productDao()

        // Marking in case error occur (neko/bhumika)
        productId = intent.getIntExtra("productId", -1).takeIf {
            it != -1
        }

        barcode = intent.getStringExtra("barcode")
        imageUrl = intent.getStringExtra("imageUrl")

        // The scan icons only make sense for products that came from a barcode scan.
        val fromBarcode = !barcode.isNullOrBlank()

        findViewById<LinearLayout>(R.id.expiryScanIcons).visibility =
            if (fromBarcode) View.VISIBLE else View.GONE

        if (fromBarcode) {
            // Keep typed dates from running underneath the two icons.
            etExpiryDate.setPaddingRelative(
                etExpiryDate.paddingStart,
                etExpiryDate.paddingTop,
                dp(104),
                etExpiryDate.paddingBottom
            )
        }
        // Get existing product information when editing
        val existingProductName = intent.getStringExtra("productName")
        val existingExpiryDate = intent.getStringExtra("expiryDate")
        val existingLocation = intent.getStringExtra("location")
        val existingCategory = intent.getStringExtra("category")

        if (!existingCategory.isNullOrBlank() &&
            categories.contains(existingCategory)
        ) {
            actvCategory.setText(existingCategory, false)
        }

        if (!existingProductName.isNullOrBlank()) {
            etProductName.setText(existingProductName)
        }

        if (!existingExpiryDate.isNullOrBlank()) {
            etExpiryDate.setText(existingExpiryDate)
        }

        if (!existingLocation.isNullOrBlank()) {
            etLocation.setText(existingLocation)
        }

        // When editing, show how many are in stock.
        productId?.let { editingId ->
            lifecycleScope.launch {
                val userId = CurrentUserProvider.getUserId() ?: return@launch
                val current = productDao.getProductById(editingId, userId) ?: return@launch
                etQuantity.setText(
                    if (current.quantity % 1.0 == 0.0) current.quantity.toInt().toString()
                    else current.quantity.toString()
                )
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

    private fun saveProduct() {
        val productName = etProductName.text.toString().trim()
        val expiryDate = etExpiryDate.text.toString().trim()
        val location = etLocation.text.toString().trim()
        val category = actvCategory.text.toString().trim()

        val quantity = etQuantity.text.toString().trim().toIntOrNull()
        if (quantity == null || quantity < 1) {
            etQuantity.error = "Enter 1 or more"
            return
        }

        if (category !in categories) {
            actvCategory.error = "Please select a valid category"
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
                    quantity = quantity.toDouble()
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
                    quantity = quantity.toDouble(),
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