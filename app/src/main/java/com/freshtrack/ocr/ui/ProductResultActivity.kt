package com.freshtrack.ocr.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import coil.load
import com.freshtrack.ocr.DietChecker
import com.freshtrack.ocr.DietProfileStore
import com.freshtrack.ocr.DietWarning
import com.freshtrack.ocr.ProductFacts
import com.freshtrack.ocr.R
import com.freshtrack.ocr.data.GuideBasis
import com.freshtrack.ocr.data.GuideResult
import com.freshtrack.ocr.data.ProductGuideGenerator
import com.freshtrack.ocr.data.ProductInfo
import com.freshtrack.ocr.data.ProductLookupResult
import com.freshtrack.ocr.data.ProductRepository
import kotlinx.coroutines.launch
import java.util.Locale

class ProductResultActivity : AppCompatActivity() {

    private val repository = ProductRepository()
    private val guideGenerator = ProductGuideGenerator()


    private val saveProductLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == Activity.RESULT_OK) finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_product_result)

        findViewById<ImageButton>(R.id.backButton).setOnClickListener { finish() }

        val barcode = intent.getStringExtra(EXTRA_BARCODE)
        if (barcode.isNullOrBlank()) {
            Toast.makeText(this, "No barcode received", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        findViewById<TextView>(R.id.barcodeLabel).text = "Barcode: $barcode"
        lookupProduct(barcode)
    }

    private fun lookupProduct(barcode: String) {
        setLoading(true)
        lifecycleScope.launch {
            when (val result = repository.lookup(barcode)) {
                is ProductLookupResult.Found ->
                    showProduct(result.product, aiSuggested = false)

                is ProductLookupResult.AiSuggestion ->
                    showProduct(result.product, aiSuggested = true)

                is ProductLookupResult.NotFound ->
                    showMessage("Product not found", notFoundMessage(result.aiNote))

                is ProductLookupResult.Error ->
                    showMessage("Lookup failed", result.message)
            }
            setLoading(false)
        }
    }

    private fun notFoundMessage(aiNote: String?): String {
        val openFacts = "This barcode isn't in the Open Facts databases yet."
        val ai = aiNote ?: "An AI web search couldn't identify it either."
        return "$openFacts $ai Please check the packaging for the ingredients."
    }

    private fun showProduct(product: ProductInfo, aiSuggested: Boolean) {
        findViewById<TextView>(R.id.allergensWarning).visibility = View.GONE
        findViewById<TextView>(R.id.allergenUnknownNote).visibility = View.VISIBLE
        findViewById<View>(R.id.nutritionCard).visibility = View.GONE
        findViewById<TextView>(R.id.productName).text = product.name

        findViewById<TextView>(R.id.productBrand).apply {
            text = product.brand.orEmpty()
            visibility = if (product.brand.isNullOrBlank()) View.GONE else View.VISIBLE
        }

        showImage(product.imageUrl)
        showAllergens(product.allergens)
        showDietCheck(product)

        findViewById<View>(R.id.ingredientsSection).visibility = View.VISIBLE
        findViewById<TextView>(R.id.ingredientsText).text =
            product.ingredientsText?.takeIf { it.isNotBlank() }
                ?: "Ingredients information not available."

        val dataNote = findViewById<TextView>(R.id.dataNote)

        if (aiSuggested) {
            // Clearly label anything that did not come from Open Food Facts.
            findViewById<TextView>(R.id.messageText).apply {
                text = "AI suggestion, not verified. This product wasn't found in Open Food Facts, " +
                        "so these details come from an AI web search and may be wrong. " +
                        "Allergen information isn't available. Please check the packaging."
                setTextColor(getColor(R.color.warning_amber))
                visibility = View.VISIBLE
            }
            dataNote.text = "This information came from an AI web search, not from Open Food Facts. " +
                    "It can be wrong or incomplete, so please check the packaging."
        } else {
            // Skincare and other non-food products have no nutrition table, so hide that card.
            val hasNutritionTable =
                product.productType != "beauty" &&
                        product.productType != "product"

            if (hasNutritionTable) {
                val nutritionText = buildNutritionText(product)

                if (product.nutriments != null &&
                    nutritionText != "Nutrition information not available."
                ) {
                    findViewById<TextView>(R.id.nutritionFacts).text = nutritionText
                    findViewById<View>(R.id.nutritionCard).visibility = View.VISIBLE
                }
            }
        }

        dataNote.visibility = View.VISIBLE
        setupGuideCard(product, aiSuggested)
        setupSaveCard(product)
    }

    private fun setupGuideCard(product: ProductInfo, aiSuggested: Boolean) {
        val card = findViewById<View>(R.id.guideCard)
        val button = findViewById<Button>(R.id.guideButton)
        val progress = findViewById<ProgressBar>(R.id.guideProgress)
        val guideText = findViewById<TextView>(R.id.guideText)
        val note = findViewById<TextView>(R.id.guideNote)

        card.visibility = View.VISIBLE
        guideText.visibility = View.GONE
        note.visibility = View.GONE
        button.visibility = View.VISIBLE
        button.isEnabled = true

        button.setOnClickListener {
            button.isEnabled = false
            progress.visibility = View.VISIBLE
            note.visibility = View.GONE

            lifecycleScope.launch {
                // An ingredient list that came from the AI is treated as AI-sourced in the label.
                val result = guideGenerator.generate(product)
                progress.visibility = View.GONE

                when (result) {
                    is GuideResult.Ready -> {
                        guideText.text = result.text
                        guideText.visibility = View.VISIBLE
                        button.visibility = View.GONE
                        note.text = when {
                            result.basis == GuideBasis.OPEN_FACTS_INGREDIENTS && !aiSuggested ->
                                "AI guide based on the Open Facts ingredient list. General information, not medical advice."
                            result.basis == GuideBasis.OPEN_FACTS_INGREDIENTS ->
                                "AI guide based on an ingredient list found by AI web search, which may be wrong. Not medical advice."
                            result.basis == GuideBasis.AI_SEARCH_INGREDIENTS ->
                                "AI guide using ingredients found by AI web search, which may be wrong. Please check the packaging. Not medical advice."
                            else ->
                                "No ingredient list was available, so this only describes this type of product in general. Not medical advice."
                        }
                        note.visibility = View.VISIBLE
                    }

                    is GuideResult.Unavailable -> {
                        note.text = result.reason
                        note.visibility = View.VISIBLE
                        button.isEnabled = true
                    }
                }
            }
        }
    }

    private fun showImage(url: String?) {
        val imageView = findViewById<ImageView>(R.id.productImage)
        if (url.isNullOrBlank()) {
            imageView.visibility = View.GONE
            return
        }
        imageView.visibility = View.VISIBLE
        imageView.load(url) {
            crossfade(true)
            // A broken image link should not leave an empty box on screen.
            listener(onError = { _, _ -> imageView.visibility = View.GONE })
        }
    }

    private fun showAllergens(allergens: List<String>) {
        val warning = findViewById<TextView>(R.id.allergensWarning)
        val unknownNote = findViewById<TextView>(R.id.allergenUnknownNote)

        if (allergens.isEmpty()) {
            warning.visibility = View.GONE
            unknownNote.visibility = View.VISIBLE
            return
        }

        warning.text = "Declared allergens: " +
                allergens.joinToString(", ") { it.replace('-', ' ') }

        warning.visibility = View.VISIBLE
        unknownNote.visibility = View.GONE
    }

    private fun showDietCheck(product: ProductInfo) {
        val card = findViewById<View>(R.id.dietCard)
        val profile = DietProfileStore.load(this)
        if (profile.isEmpty) {
            card.visibility = View.GONE
            return
        }

        val n = product.nutriments
        val warnings = DietChecker.check(
            profile,
            ProductFacts(
                allergenTags = product.allergens,
                ingredients = product.ingredientsText,
                analysisTags = product.analysisTags,
                sugarsPer100g = n?.sugarsPer100g,
                saltPer100g = n?.saltPer100g,
                saturatedFatPer100g = n?.saturatedFatPer100g
            )
        )
        if (warnings.isEmpty()) {
            card.visibility = View.GONE
            return
        }

        val text = android.text.SpannableStringBuilder()
        warnings.forEachIndexed { index, w ->
            if (index > 0) text.append("\n\n")
            val start = text.length
            val marker = when (w.level) {
                DietWarning.Level.DANGER -> "Warning: "
                DietWarning.Level.CAUTION -> "Caution: "
                DietWarning.Level.INFO -> "Note: "
            }
            text.append(marker).append(w.text)
            val color = when (w.level) {
                DietWarning.Level.DANGER -> getColor(R.color.error_bright)
                DietWarning.Level.CAUTION -> getColor(R.color.warning_amber)
                DietWarning.Level.INFO -> getColor(R.color.text_secondary)
            }
            text.setSpan(
                android.text.style.ForegroundColorSpan(color),
                start, start + marker.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
            text.setSpan(
                android.text.style.StyleSpan(android.graphics.Typeface.BOLD),
                start, start + marker.length, android.text.Spanned.SPAN_EXCLUSIVE_EXCLUSIVE
            )
        }
        findViewById<TextView>(R.id.dietWarnings).text = text
        card.visibility = View.VISIBLE
    }

    private fun buildNutritionText(product: ProductInfo): String {
        val n = product.nutriments ?: return "Nutrition information not available."
        val lines = listOfNotNull(
            n.energyKcalPer100g?.let { "Energy: ${fmt(it)} kcal" },
            n.proteinsPer100g?.let { "Protein: ${fmt(it)} g" },
            n.carbohydratesPer100g?.let { "Carbs: ${fmt(it)} g" },
            n.sugarsPer100g?.let { "   of which sugars: ${fmt(it)} g" },
            n.fatPer100g?.let { "Fat: ${fmt(it)} g" },
            n.saturatedFatPer100g?.let { "   of which saturated: ${fmt(it)} g" },
            n.fiberPer100g?.let { "Fiber: ${fmt(it)} g" },
            n.saltPer100g?.let { "Salt: ${fmt(it)} g" }
        )
        if (lines.isEmpty()) return "Nutrition information not available."
        return "Per 100 g:\n" + lines.joinToString("\n")
    }

    private fun fmt(value: Double): String =
        if (value % 1.0 == 0.0) value.toInt().toString()
        else String.format(Locale.US, "%.1f", value)


    private fun setupSaveCard(product: ProductInfo) {
        val input = findViewById<EditText>(R.id.productNameInput)
        val button = findViewById<Button>(R.id.addButton)

        findViewById<View>(R.id.addCard).visibility = View.VISIBLE
        input.setText(product.name)

        button.setOnClickListener {
            // If the user clears the name box, fall back to the product's own name.
            val name = input.text.toString().trim().ifBlank { product.name }

            val intent = Intent(this, AddProductActivity::class.java)
                .putExtra("productName", name)
                .putExtra("barcode", product.barcode)
                .putExtra("imageUrl", product.imageUrl)

            // Skincare barcodes start in the Cosmetics category. The user can change it.
            if (product.productType == "beauty") {
                intent.putExtra("category", "Cosmetics")
            }

            saveProductLauncher.launch(intent)
        }
    }

    private fun showMessage(title: String, message: String) {
        findViewById<TextView>(R.id.productName).text = title
        findViewById<TextView>(R.id.messageText).apply {
            text = message
            visibility = View.VISIBLE
        }
    }

    private fun setLoading(loading: Boolean) {
        findViewById<View>(R.id.progressBar).visibility = if (loading) View.VISIBLE else View.GONE
    }

    companion object {
        const val EXTRA_BARCODE = "extra_barcode"
    }
}