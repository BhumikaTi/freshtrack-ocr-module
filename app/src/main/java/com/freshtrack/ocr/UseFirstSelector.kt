package com.freshtrack.ocr

import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductCategories
import java.time.DateTimeException
import java.time.LocalDate
import java.time.YearMonth
import java.time.temporal.ChronoUnit

/** How soon a "use first" item runs out. */
enum class Urgency {
    TODAY,          // expires today
    WITHIN_3_DAYS,  // 1 to 3 days left
    THIS_WEEK,      // 4 to 7 days left
    LATER           // 8 or more days left
}

/** An item that is still good and expires soon, with the days left. */
data class UseFirstItem(
    val product: Product,
    val expiry: LocalDate,
    val daysLeft: Int,
    val urgency: Urgency
) {
    /** False for medicines, cosmetics, personal care, cleaning and pet items. */
    val isFood: Boolean get() = UseFirstSelector.isFood(product.category)
}

/** An item whose date has passed. Shown separately and never as "use first". */
data class ExpiredItem(
    val product: Product,
    val expiry: LocalDate,
    val daysAgo: Int
)

data class UseFirstResult(
    /** Items that are still good and expire soon: food first, then other products. */
    val useFirst: List<UseFirstItem>,
    /** Anything past its date, most recently expired first. Check and discard. */
    val expired: List<ExpiredItem>,
    /** Food whose date could not be read. */
    val unknownDate: List<Product>
) {
    /** The first [count] items, for a small card on the home screen. */
    fun top(count: Int): List<UseFirstItem> = useFirst.take(count)
}

/**
 * Works out which products to use first.
 *
 * Rules:
 *  1. Each saved date is read into a real date. A month-and-year date such as 11/2026 counts
 *     as the last day of that month.
 *  2. A date before today means expired. Expired items are listed separately, for every
 *     category, and are never put in the "use first" list.
 *  3. Food is always a "use first" candidate, however far away its date is.
 *     Medicines, cosmetics, personal care, cleaning and pet items only count when they expire
 *     within [USE_FIRST_WINDOW_DAYS] days (two weeks); otherwise they are left out.
 *  4. Order: anything expiring within two weeks comes first (food before other products),
 *     soonest expiry first; then food that expires later. So an antiseptic cream that expires
 *     next week beats a tin of food that expires in five weeks. On the same day fresh food
 *     (fruit, dairy, meat, bakery) comes before drinks, snacks and pantry items, then by name.
 *  5. Food with a date that cannot be read goes in its own list. A date is never guessed.
 *
 * This file does not touch the database or any screen, so it can be tested on its own.
 */
object UseFirstSelector {

    /** Food categories (the same names as the category list in the app). */
    private val FOOD_ORDER = listOf(
        "fruits & vegetables",
        "dairy",
        "meat & seafood",
        "bakery",
        "beverages",
        "snacks",
        "pantry",
        "other"           // the default category: could be food, so it is included
    )

    private val NOT_FOOD = setOf(
        "personal care",
        "cleaning supplies",
        "pet supplies",
        "cosmetics",
        "medicines"
    )

    /** Non-food items only count as "use first" inside this many days. */
    const val USE_FIRST_WINDOW_DAYS = 14

    fun select(
        products: List<Product>,
        today: LocalDate = LocalDate.now(),
        windowDays: Int = USE_FIRST_WINDOW_DAYS
    ): UseFirstResult {

        val useFirst = ArrayList<UseFirstItem>()
        val expired = ArrayList<ExpiredItem>()
        val unknown = ArrayList<Product>()

        for (product in products) {

            val expiry = parseExpiry(product.expiryDate)
            val food = isFood(product.category)

            if (expiry == null) {
                if (food) unknown += product
                continue
            }

            val daysLeft = ChronoUnit.DAYS.between(today, expiry).toInt()

            when {
                daysLeft < 0 ->
                    expired += ExpiredItem(product, expiry, -daysLeft)

                daysLeft <= windowDays || food ->
                    useFirst += UseFirstItem(product, expiry, daysLeft, urgencyOf(daysLeft))

                else -> Unit   // non-food that lasts a long time: no nudge
            }
        }

        return UseFirstResult(
            useFirst = useFirst.sortedWith(
                compareBy<UseFirstItem> { if (it.daysLeft <= windowDays) 0 else 1 }
                    .thenBy { if (it.isFood) 0 else 1 }
                    .thenBy { it.expiry }
                    .thenBy { freshnessRank(it.product.category) }
                    .thenBy { it.product.productName.lowercase() }
            ),
            expired = expired.sortedWith(
                compareByDescending<ExpiredItem> { it.expiry }
                    .thenBy { it.product.productName.lowercase() }
            ),
            unknownDate = unknown.sortedBy { it.productName.lowercase() }
        )
    }

    fun isFood(category: String): Boolean {
        val main = ProductCategories.main(category).lowercase()
        return main == "food" || main == "other"
    }

    fun urgencyOf(daysLeft: Int): Urgency = when {
        daysLeft <= 0 -> Urgency.TODAY
        daysLeft <= 3 -> Urgency.WITHIN_3_DAYS
        daysLeft <= 7 -> Urgency.THIS_WEEK
        else -> Urgency.LATER
    }

    /** Reads the saved date text. Returns null if it cannot be read. */
    fun parseExpiry(text: String): LocalDate? {
        val result = ExpiryDateParser.extract(text) ?: return null
        return try {
            val day = result.day
            if (day != null) {
                LocalDate.of(result.year, result.month, day)
            } else {
                YearMonth.of(result.year, result.month).atEndOfMonth()
            }
        } catch (e: DateTimeException) {
            null
        }
    }

    private fun freshnessRank(category: String): Int {
        val index = FOOD_ORDER.indexOf(ProductCategories.parse(category).second.lowercase())
        return if (index >= 0) index else FOOD_ORDER.size
    }
}