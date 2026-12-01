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

    private var productId: Int? = null

    private var barcode: String? = null
    private var imageUrl: String? = null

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

        etExpiryDate.showSoftInputOnFocus = false

        val categoryAdapter = ArrayAdapter(
            this,
            R.layout.item_category_dropdown,
            categories
        )

        actvCategory.setAdapter(categoryAdapter)
        actvCategory.setText("Other", false)

        val database = ProductDatabase.getDatabase(this)
        productDao = database.productDao()

        productId = intent.getIntExtra("productId", -1).takeIf {
            it != -1
        }

        barcode = intent.getStringExtra("barcode")
        imageUrl = intent.getStringExtra("imageUrl")

        val fromBarcode = !barcode.isNullOrBlank()

        findViewById<LinearLayout>(R.id.expiryScanIcons).visibility =
            if (fromBarcode) View.VISIBLE else View.GONE

        if (fromBarcode) {
            etExpiryDate.setPaddingRelative(
                etExpiryDate.paddingStart,
                etExpiryDate.paddingTop,
                dp(104),
                etExpiryDate.paddingBottom
            )
        }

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

        if (productId == null) {
            var suggested: String? = null
            var settingLocation = false
            var suggestedCategory: String? = null

            fun autofillCategory() {
                val current = actvCategory.text?.toString().orEmpty().trim()
                if (current != "Other" && current != suggestedCategory) return
                val guess = CategoryGuesser.guess(etProductName.text?.toString()) ?: return
                actvCategory.setText(guess, false)
                suggestedCategory = guess
            }

            fun autofillLocation() {
                val current = etLocation.text?.toString().orEmpty().trim()
                if (current.isNotEmpty() && current != suggested) return
                val guess = LocationGuesser.guess(
                    etProductName.text?.toString(),
                    actvCategory.text?.toString()
                )
                settingLocation = true
                if (guess != null) {
                    etLocation.setText(guess)
                    suggested = guess
                } else if (current == suggested) {
                    etLocation.setText("")
                    suggested = null
                }
                settingLocation = false
            }

            etProductName.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    autofillCategory()
                    autofillLocation()
                }
            })
            actvCategory.setOnItemClickListener { _, _, _, _ ->
                suggestedCategory = null
                autofillLocation()
            }

            etLocation.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, st: Int, c: Int, a: Int) {}
                override fun onTextChanged(s: CharSequence?, st: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) {
                    if (!settingLocation && s?.toString()?.trim() != suggested) suggested = null
                }
            })

            autofillCategory()
            autofillLocation()
        }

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