package com.freshtrack.ocr

import com.freshtrack.ocr.data.ConsumptionEvent
import com.freshtrack.ocr.data.Product
import java.time.Instant
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId

/** How many items were used and how many were wasted in one month. */
data class MonthStats(val used: Double, val wasted: Double)

/**
 * Works out "used" and "wasted" from data the app already stores, so no
 * database change is needed.
 *
 *  - used   = sum of consumption events in the month (Undo writes a negative
 *             event, so it cancels out).
 *  - wasted = quantity still left on a product that was removed AFTER its
 *             expiry date, during the month.
 */
object WasteStats {

    fun forMonth(
        month: YearMonth,
        products: List<Product>,
        events: List<ConsumptionEvent>,
        zone: ZoneId = ZoneId.systemDefault()
    ): MonthStats {
        val used = events
            .filter { YearMonth.from(Instant.ofEpochMilli(it.consumedAt).atZone(zone)) == month }
            .sumOf { it.quantity }

        val wasted = products
            .filter { isWaste(it, zone) }
            .filter {
                YearMonth.from(Instant.ofEpochMilli(it.deletedAt!!).atZone(zone)) == month
            }
            .sumOf { it.quantity }

        return MonthStats(used = maxOf(used, 0.0), wasted = wasted)
    }

    /** Removed, something was left, and it had already expired when removed. */
    fun isWaste(product: Product, zone: ZoneId = ZoneId.systemDefault()): Boolean {
        val deletedAt = product.deletedAt ?: return false
        if (product.quantity <= 0.0) return false
        val expiry: LocalDate = UseFirstSelector.parseExpiry(product.expiryDate) ?: return false
        val removedOn = Instant.ofEpochMilli(deletedAt).atZone(zone).toLocalDate()
        return expiry.isBefore(removedOn)
    }

    fun format(stats: MonthStats): String {
        fun n(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else String.format("%.1f", v)
        return "This month: ${n(stats.used)} used · ${n(stats.wasted)} wasted"
    }
}