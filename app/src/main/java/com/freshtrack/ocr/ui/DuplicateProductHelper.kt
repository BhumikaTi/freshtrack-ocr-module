package com.freshtrack.ocr.ui

import android.content.Context
import com.freshtrack.ocr.QuantityUnits
import com.freshtrack.ocr.data.Product
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.math.roundToLong

object DuplicateProductHelper {

    fun formatQuantity(quantity: Double): String = QuantityUnits.number(quantity)

    fun formatStockLabel(quantity: Double, unitCode: String?): String {
        val option = QuantityUnits.option(unitCode)
        return if (option.suffix.isBlank()) {
            "Qty: ${QuantityUnits.number(quantity)}"
        } else {
            QuantityUnits.format(quantity, option.code)
        }
    }

    /**
     * Adds [addedQty] (in [addedUnit]) onto [existingQty] (in [existingUnit]).
     * Converts between g/kg and ml/L automatically. Returns null if the units cannot be combined.
     */
    fun combineQuantities(
        existingQty: Double,
        existingUnit: String?,
        addedQty: Double,
        addedUnit: String?
    ): Double? {
        val target = QuantityUnits.option(existingUnit).code
        val incoming = QuantityUnits.option(addedUnit).code

        val converted = when {
            target == incoming -> addedQty
            target == "kg" && incoming == "g" -> addedQty / 1000.0
            target == "g" && incoming == "kg" -> addedQty * 1000.0
            target == "l" && incoming == "ml" -> addedQty / 1000.0
            target == "ml" && incoming == "l" -> addedQty * 1000.0
            else -> return null
        }

        return ((existingQty + converted) * 100.0).roundToLong() / 100.0
    }

    fun showDuplicateDialog(
        context: Context,
        newExpiryDate: String,
        newQuantityUnit: String = QuantityUnits.DEFAULT,
        matches: List<Product>,
        onMerge: (Product) -> Unit,
        onSaveSeparate: () -> Unit,
        onCancel: () -> Unit
    ) {
        val sameDateMatches = matches.filter {
            it.expiryDate.trim().equals(newExpiryDate.trim(), ignoreCase = true)
        }

        val mergeableMatch = sameDateMatches.firstOrNull {
            combineQuantities(it.quantity, it.quantityUnit, 1.0, newQuantityUnit) != null
        }

        if (mergeableMatch != null) {
            val currentStock = formatStockLabel(mergeableMatch.quantity, mergeableMatch.quantityUnit)
            MaterialAlertDialogBuilder(context)
                .setTitle("Product already exists")
                .setMessage(
                    "\"${mergeableMatch.productName}\" expiring on ${mergeableMatch.expiryDate} " +
                            "is already in your list ($currentStock).\n\n" +
                            "Would you like to add to the existing quantity instead?"
                )
                .setPositiveButton("Add to existing") { _, _ ->
                    onMerge(mergeableMatch)
                }
                .setNegativeButton("Cancel") { _, _ ->
                    onCancel()
                }
                .setOnCancelListener {
                    onCancel()
                }
                .show()
        } else if (sameDateMatches.isNotEmpty()) {
            val existing = sameDateMatches.first()
            val currentStock = formatStockLabel(existing.quantity, existing.quantityUnit)
            MaterialAlertDialogBuilder(context)
                .setTitle("Product already exists")
                .setMessage(
                    "\"${existing.productName}\" expiring on ${existing.expiryDate} " +
                            "is already in your list ($currentStock), which uses a different unit.\n\n" +
                            "Do you want to save this as a separate item?"
                )
                .setPositiveButton("Save separate") { _, _ ->
                    onSaveSeparate()
                }
                .setNegativeButton("Cancel") { _, _ ->
                    onCancel()
                }
                .setOnCancelListener {
                    onCancel()
                }
                .show()
        } else {
            val first = matches.first()
            val message = if (matches.size == 1) {
                "You already have \"${first.productName}\" in your list " +
                        "(expiring ${first.expiryDate}).\n\n" +
                        "Do you want to save this as a separate item?"
            } else {
                "You already have ${matches.size} entries for \"${first.productName}\" " +
                        "in your list (earliest expiring ${first.expiryDate}).\n\n" +
                        "Do you want to save this as a separate item?"
            }

            MaterialAlertDialogBuilder(context)
                .setTitle("Product already exists")
                .setMessage(message)
                .setPositiveButton("Save separate") { _, _ ->
                    onSaveSeparate()
                }
                .setNegativeButton("Cancel") { _, _ ->
                    onCancel()
                }
                .setOnCancelListener {
                    onCancel()
                }
                .show()
        }
    }
}