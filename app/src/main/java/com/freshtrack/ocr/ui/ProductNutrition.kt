package com.freshtrack.ocr.ui

import com.freshtrack.ocr.data.Nutriments
import java.math.BigDecimal

internal object ProductNutrition {
    data class Row(val label: String, val value: String?, val detail: Boolean = false)

    fun rows(n: Nutriments?): List<Row> = buildList {
        add(Row("Energy", amount(n?.energyKcalPer100g, "kcal")))
        add(Row("Protein", amount(n?.proteinsPer100g, "g")))
        add(Row("Carbohydrate", amount(n?.carbohydratesPer100g, "g")))
        add(Row("of which sugars", amount(n?.sugarsPer100g, "g"), true))
        add(Row("Fat", amount(n?.fatPer100g, "g")))
        add(Row("of which saturated", amount(n?.saturatedFatPer100g, "g"), true))
        if (n?.fiberPer100g != null) add(Row("Fibre", amount(n.fiberPer100g, "g")))
        add(Row("Salt", amount(n?.saltPer100g, "g")))
    }

    private fun amount(value: Double?, unit: String): String? {
        if (value == null || !value.isFinite() || value < 0) return null
        // Preserve small nonzero amounts instead of rounding them down to zero.
        return BigDecimal.valueOf(value).stripTrailingZeros().toPlainString() + " " + unit
    }
}
