package com.freshtrack.ocr

/** What happened when some of a product was used. */
data class ConsumeResult(
    /** Quantity left after using it (never below 0). */
    val remaining: Double,
    /** How much was actually used (less than asked for if there wasn't enough). */
    val consumed: Double,
    /** True when nothing is left, so the product should be removed from the list. */
    val usedUp: Boolean
)

/**
 * Rules for using up part of a product, with no database or Android code so they can be
 * tested alone. Quantity is a Double to match Product.quantity (for example 0.5 of a pack).
 *
 * - Using some lowers the quantity and records how much was really used.
 * - You can't use more than is left, and quantity never goes below 0.
 * - When nothing is left the product is used up (the app then soft-deletes it, and the
 *   consumption history stays).
 * - [restore] is for Undo: it puts back what a consume took.
 */
object StockRules {

    private const val EPSILON = 1e-9

    fun consume(quantity: Double, amount: Double = 1.0): ConsumeResult {
        val have = quantity.coerceAtLeast(0.0)
        val used = amount.coerceAtLeast(0.0).coerceAtMost(have)
        val left = have - used
        return ConsumeResult(
            remaining = if (left < EPSILON) 0.0 else left,
            consumed = used,
            usedUp = left < EPSILON
        )
    }

    fun restore(quantity: Double, amount: Double): Double =
        quantity.coerceAtLeast(0.0) + amount.coerceAtLeast(0.0)
}