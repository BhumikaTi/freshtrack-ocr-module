package com.freshtrack.ocr.ui

import android.os.Bundle
import android.view.inputmethod.EditorInfo
import android.view.WindowManager
import android.widget.ImageButton
import androidx.appcompat.app.AppCompatActivity
import androidx.core.widget.doAfterTextChanged
import com.freshtrack.ocr.DietOptions
import com.freshtrack.ocr.DietProfile
import com.freshtrack.ocr.DietProfileStore
import com.freshtrack.ocr.R
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.button.MaterialButton
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

class DietProfileActivity : AppCompatActivity() {

    private lateinit var allergens: ChipGroup
    private lateinit var diets: ChipGroup
    private lateinit var conditions: ChipGroup
    private lateinit var custom: ChipGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diet_profile)

        findViewById<ImageButton>(R.id.dietBack).setOnClickListener { finish() }

        allergens = findViewById(R.id.chipsAllergens)
        diets = findViewById(R.id.chipsDiet)
        conditions = findViewById(R.id.chipsConditions)
        custom = findViewById(R.id.chipsCustom)

        val saved = DietProfileStore.load(this)

        fill(allergens, DietOptions.ALLERGENS, saved.allergens)
        fill(diets, DietOptions.DIETS, setOf(saved.diet))
        fill(conditions, DietOptions.CONDITIONS, saved.conditions)
        saved.customAllergens.sorted().forEach { addCustomChip(it) }

        findViewById<android.view.View>(R.id.rowCustomAllergy).setOnClickListener { showCustomSheet() }
    }

    private fun showCustomSheet() {
        val dialog = BottomSheetDialog(this)
        val view = layoutInflater.inflate(R.layout.sheet_custom_allergy, null)
        dialog.setContentView(view)
        dialog.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE or WindowManager.LayoutParams.SOFT_INPUT_STATE_VISIBLE)

        val layout = view.findViewById<TextInputLayout>(R.id.sheetLayout)
        val input = view.findViewById<TextInputEditText>(R.id.sheetInput)
        val suggestions = view.findViewById<ChipGroup>(R.id.sheetSuggestions)

        val taken = words(custom)
        SUGGESTIONS.filter { it.lowercase() !in taken }.forEach { name ->
            val chip = Chip(this).apply {
                text = name
                setChipBackgroundColorResource(R.color.diet_suggestion_bg)
                setTextColor(getColor(R.color.text_primary))
                chipStrokeWidth = 0f
                setOnClickListener {
                    input.setText(name)
                    input.setSelection(name.length)
                    layout.error = null
                }
            }
            suggestions.addView(chip)
        }

        fun submit() {
            when (val result = DietOptions.addCustom(input.text?.toString().orEmpty(), words(custom))) {
                is DietOptions.CustomResult.Ok -> {
                    addCustomChip(result.word)
                    save()
                    dialog.dismiss()
                }
                is DietOptions.CustomResult.Error -> layout.error = result.message
            }
        }

        view.findViewById<android.view.View>(R.id.sheetClose).setOnClickListener { dialog.dismiss() }
        view.findViewById<MaterialButton>(R.id.sheetSave).setOnClickListener { submit() }
        input.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submit()
                true
            } else false
        }
        input.doAfterTextChanged { layout.error = null }

        dialog.setOnShowListener {
            input.requestFocus()
        }
        dialog.show()
    }

    private fun addCustomChip(word: String) {
        val chip = (layoutInflater.inflate(R.layout.item_diet_chip, custom, false) as Chip).apply {
            id = android.view.View.generateViewId()
            text = word
            tag = word
            isCheckable = false
            setChipBackgroundColorResource(R.color.green_primary)
            setTextColor(getColor(R.color.on_primary))
            setCloseIconTintResource(R.color.on_primary)
            isCloseIconVisible = true
            setOnCloseIconClickListener {
                custom.removeView(this)
                save()
            }
        }
        custom.addView(chip)
    }

    private fun fill(group: ChipGroup, options: List<DietOptions.Option>, selected: Set<String>) {
        options.forEach { option ->
            val chip = (layoutInflater.inflate(R.layout.item_diet_chip, group, false) as Chip).apply {
                id = android.view.View.generateViewId()
                text = option.label
                tag = option.key
                isCheckable = true
                isChecked = option.key in selected
                setOnCheckedChangeListener { _, _ -> save() }
            }
            group.addView(chip)
        }
    }

    private fun keys(group: ChipGroup): Set<String> =
        (0 until group.childCount)
            .map { group.getChildAt(it) as Chip }
            .filter { it.isChecked }
            .map { it.tag as String }
            .toSet()

    private fun words(group: ChipGroup): Set<String> =
        (0 until group.childCount).map { group.getChildAt(it).tag as String }.toSet()

    private fun save() {
        if (!::custom.isInitialized) return
        val diet = keys(diets).firstOrNull() ?: DietOptions.DIET_NONE
        DietProfileStore.save(this, DietProfile(keys(allergens), diet, keys(conditions), words(custom)))
    }

    private companion object {
        val SUGGESTIONS = listOf("Kiwi", "Banana", "Corn", "Celery", "Strawberry", "Coconut", "Garlic", "Mango")
    }
}