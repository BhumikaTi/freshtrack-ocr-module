package com.freshtrack.ocr.ui

import com.freshtrack.ocr.data.Nutriments
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProductNutritionTest {
    private fun nutrients(energy: Double? = null, salt: Double? = null) =
        Nutriments(energy, null, null, null, null, null, null, salt)

    @Test fun unavailableNutritionDoesNotBecomeZero() {
        assertTrue(ProductNutrition.rows(null).all { it.value == null })
    }

    @Test fun aReportedZeroIsKeptSeparateFromMissingValues() {
        val rows = ProductNutrition.rows(nutrients(energy = 0.0))
        assertEquals("0 kcal", rows.first { it.label == "Energy" }.value)
        assertNull(rows.first { it.label == "Protein" }.value)
    }

    @Test fun smallAmountsAreNotRoundedToZeroAndUnitsArePreserved() {
        val rows = ProductNutrition.rows(nutrients(energy = 28.5, salt = 0.004))
        assertEquals("28.5 kcal", rows.first { it.label == "Energy" }.value)
        assertEquals("0.004 g", rows.first { it.label == "Salt" }.value)
    }

    @Test fun invalidNutritionIsNotDisplayedAsARealAmount() {
        for (invalid in listOf(-1.0, Double.NaN, Double.POSITIVE_INFINITY, Double.NEGATIVE_INFINITY)) {
            assertTrue(ProductNutrition.rows(nutrients(invalid, invalid)).all { it.value == null })
        }
    }
}
