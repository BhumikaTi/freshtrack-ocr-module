package com.freshtrack.ocr.ui

import android.os.Bundle
import android.widget.ImageButton
import androidx.appcompat.app.AppCompatActivity
import com.freshtrack.ocr.DietOptions
import com.freshtrack.ocr.DietProfile
import com.freshtrack.ocr.DietProfileStore
import com.freshtrack.ocr.R
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup

class DietProfileActivity : AppCompatActivity() {

    private lateinit var allergens: ChipGroup
    private lateinit var diets: ChipGroup
    private lateinit var conditions: ChipGroup

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_diet_profile)

        findViewById<ImageButton>(R.id.dietBack).setOnClickListener { finish() }

        allergens = findViewById(R.id.chipsAllergens)
        diets = findViewById(R.id.chipsDiet)
        conditions = findViewById(R.id.chipsConditions)

        val saved = DietProfileStore.load(this)

        fill(allergens, DietOptions.ALLERGENS, saved.allergens)
        fill(diets, DietOptions.DIETS, setOf(saved.diet))
        fill(conditions, DietOptions.CONDITIONS, saved.conditions)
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

    private fun save() {
        if (!::conditions.isInitialized) return
        val diet = keys(diets).firstOrNull() ?: DietOptions.DIET_NONE
        DietProfileStore.save(this, DietProfile(keys(allergens), diet, keys(conditions)))
    }
}
