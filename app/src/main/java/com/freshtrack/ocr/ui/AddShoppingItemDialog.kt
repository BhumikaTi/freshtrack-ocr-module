package com.freshtrack.ocr.ui

import android.app.AlertDialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.freshtrack.ocr.QuantityUnits
import com.freshtrack.ocr.data.InventoryRepository
import com.freshtrack.ocr.auth.InventorySession
import com.freshtrack.ocr.R
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.data.ShoppingItem
import com.google.android.material.button.MaterialButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import kotlinx.coroutines.launch
import kotlin.math.round

object AddShoppingItemDialog {

    fun show(
        activity: AppCompatActivity,
        onSaved: () -> Unit
    ) {
        val view = LayoutInflater.from(activity)
            .inflate(R.layout.dialog_add_shopping_item, null)

        val tilName = view.findViewById<TextInputLayout>(R.id.tilShoppingItemName)
        val etName = view.findViewById<TextInputEditText>(R.id.etShoppingItemName)
        val btnMinus = view.findViewById<MaterialButton>(R.id.btnQtyMinus)
        val etQuantity = view.findViewById<EditText>(R.id.etShoppingQuantity)
        val btnPlus = view.findViewById<MaterialButton>(R.id.btnQtyPlus)
        val tvQuantityError = view.findViewById<TextView>(R.id.tvQuantityError)
        val unitChipsContainer = view.findViewById<LinearLayout>(R.id.layoutUnitChips)
        val btnCancel = view.findViewById<MaterialButton>(R.id.btnCancelShoppingItem)
        val btnSave = view.findViewById<MaterialButton>(R.id.btnSaveShoppingItem)

        var selectedUnitCode = QuantityUnits.DEFAULT
        var userEditedQuantity = false
        var updatingQuantityText = false

        fun dp(value: Int): Int = (value * activity.resources.displayMetrics.density).toInt()

        fun setQuantityValue(value: Double) {
            updatingQuantityText = true
            etQuantity.setText(QuantityUnits.number(roundQty(value)))
            etQuantity.setSelection(etQuantity.text?.length ?: 0)
            tvQuantityError.visibility = View.GONE
            updatingQuantityText = false
        }

        etQuantity.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                if (!updatingQuantityText) {
                    userEditedQuantity = true
                    tvQuantityError.visibility = View.GONE
                }
            }
        })

        etName.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                tilName.error = null
            }
        })

        // Build horizontal unit pill buttons from QuantityUnits so they stay synced with Add Product.
        val unitLabels = QuantityUnits.labels()
        val unitButtons = mutableListOf<Pair<String, MaterialButton>>()

        fun updateChipSelection() {
            val greenPrimary = ContextCompat.getColor(activity, R.color.green_primary)
            val onPrimary = ContextCompat.getColor(activity, R.color.on_primary)
            val cardBg = ContextCompat.getColor(activity, R.color.card_dark)
            val textPrimary = ContextCompat.getColor(activity, R.color.text_primary)
            val borderLight = ContextCompat.getColor(activity, R.color.border_light)

            unitButtons.forEach { (code, button) ->
                val isSelected = code == selectedUnitCode
                if (isSelected) {
                    button.backgroundTintList = ColorStateList.valueOf(greenPrimary)
                    button.setTextColor(onPrimary)
                    button.strokeColor = ColorStateList.valueOf(greenPrimary)
                    button.strokeWidth = dp(1)
                } else {
                    button.backgroundTintList = ColorStateList.valueOf(cardBg)
                    button.setTextColor(textPrimary)
                    button.strokeColor = ColorStateList.valueOf(borderLight)
                    button.strokeWidth = dp(1)
                }
            }
        }

        unitLabels.forEachIndexed { index, label ->
            val code = QuantityUnits.codeFor(label)
            val chipButton = MaterialButton(
                activity,
                null,
                com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                text = label
                isAllCaps = false
                textSize = 13f
                cornerRadius = dp(20)
                minWidth = 0
                minimumWidth = 0
                minHeight = 0
                minimumHeight = 0
                insetTop = 0
                insetBottom = 0
                setPadding(dp(14), dp(8), dp(14), dp(8))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (index < unitLabels.lastIndex) {
                        marginEnd = dp(8)
                    }
                }
                setOnClickListener {
                    val oldStep = QuantityUnits.step(selectedUnitCode)
                    val newStep = QuantityUnits.step(code)
                    val currentQty = QuantityUnits.parse(etQuantity.text?.toString().orEmpty())

                    selectedUnitCode = code

                    if (oldStep != newStep) {
                        when {
                            // Switching to g / ml (step 100): keep large typed amounts (e.g. 500),
                            // otherwise start cleanly at 100 instead of leaving 1.
                            newStep >= 10.0 -> {
                                if (!userEditedQuantity || currentQty == null || currentQty < newStep) {
                                    setQuantityValue(newStep)
                                    userEditedQuantity = false
                                }
                            }
                            // Switching away from g / ml to kg / Litres / Qty:
                            // reset large values like 500 back to 1.
                            oldStep >= 10.0 -> {
                                if (!userEditedQuantity || currentQty == null || currentQty >= oldStep) {
                                    setQuantityValue(1.0)
                                    userEditedQuantity = false
                                }
                            }
                            else -> {
                                if (!userEditedQuantity) {
                                    setQuantityValue(1.0)
                                }
                            }
                        }
                    }

                    updateChipSelection()
                }
            }
            unitButtons.add(code to chipButton)
            unitChipsContainer.addView(chipButton)
        }

        updateChipSelection()

        btnPlus.setOnClickListener {
            userEditedQuantity = true
            val step = QuantityUnits.step(selectedUnitCode)
            val current = QuantityUnits.parse(etQuantity.text?.toString().orEmpty()) ?: 0.0
            val next = if (step >= 10.0 && current < step) step else current + step
            setQuantityValue(next)
        }

        btnMinus.setOnClickListener {
            userEditedQuantity = true
            val step = QuantityUnits.step(selectedUnitCode)
            val current = QuantityUnits.parse(etQuantity.text?.toString().orEmpty()) ?: step
            val next = roundQty(current - step)
            if (next > 0.0) {
                setQuantityValue(next)
            }
        }

        val inventory = InventoryRepository(activity)
        view.findViewById<TextView>(R.id.tvShoppingDialogTitle).text = "Add item · ${InventorySession.label(activity)}"

        val dialog = AlertDialog.Builder(activity)
            .setView(view)
            .create()

        btnCancel.setOnClickListener {
            dialog.dismiss()
        }

        btnSave.setOnClickListener {
            val name = etName.text?.toString().orEmpty().trim().replace(Regex("\\s+"), " ")
            val quantity = QuantityUnits.parse(etQuantity.text?.toString().orEmpty())

            if (name.isBlank()) {
                tilName.error = "Enter an item name"
                return@setOnClickListener
            }

            if (quantity == null) {
                tvQuantityError.text = "Enter a quantity above 0"
                tvQuantityError.visibility = View.VISIBLE
                return@setOnClickListener
            }

            btnSave.isEnabled = false

            activity.lifecycleScope.launch {
                try {
                    val userId = CurrentUserProvider.getUserId()
                    if (userId.isNullOrBlank()) {
                        btnSave.isEnabled = true
                        Toast.makeText(activity, "Please log in again.", Toast.LENGTH_SHORT).show()
                        return@launch
                    }

                    val shoppingDao = ProductDatabase.getDatabase(activity.applicationContext)
                        .shoppingItemDao()

                    val matches = inventory.itemMatches(name)

                    var mergedItem: ShoppingItem? = null
                    for (existing in matches) {
                        val combined = DuplicateProductHelper.combineQuantities(
                            existingQty = existing.quantity,
                            existingUnit = existing.quantityUnit,
                            addedQty = quantity,
                            addedUnit = selectedUnitCode
                        )
                        if (combined != null) {
                            val updated = existing.copy(
                                quantity = combined,
                                updatedAt = System.currentTimeMillis()
                            )
                            shoppingDao.updateItem(updated)
                            mergedItem = updated
                            break
                        }
                    }

                    if (mergedItem != null) {
                        val formatted = QuantityUnits.format(
                            mergedItem.quantity,
                            mergedItem.quantityUnit
                        )
                        Toast.makeText(
                            activity,
                            "${mergedItem.itemName} is already on your list — updated to $formatted",
                            Toast.LENGTH_SHORT
                        ).show()
                    } else {
                        shoppingDao.insertItem(
                            ShoppingItem(
                                itemName = name,
                                quantity = quantity,
                                quantityUnit = selectedUnitCode,
                                userId = userId,
                                householdId = inventory.scope.householdId
                            )
                        )
                        Toast.makeText(
                            activity,
                            "Shopping item added",
                            Toast.LENGTH_SHORT
                        ).show()
                    }

                    dialog.dismiss()
                    onSaved()
                } catch (_: Exception) {
                    btnSave.isEnabled = true
                    Toast.makeText(activity, "Couldn't save item", Toast.LENGTH_SHORT).show()
                }
            }
        }

        dialog.show()
        dialog.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
    }

    private fun roundQty(value: Double): Double = round(value * 100.0) / 100.0
}
