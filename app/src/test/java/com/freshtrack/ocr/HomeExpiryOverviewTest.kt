package com.freshtrack.ocr

import com.freshtrack.ocr.data.Product
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HomeExpiryOverviewTest {
    private val today = LocalDate.of(2026, 12, 9)

    private fun product(name: String, days: Long, category: String = "Food > Dairy") = Product(
        productName = name,
        expiryDate = today.plusDays(days).toString(),
        rawOcrText = "",
        category = category
    )

    @Test
    fun todayAndNextSevenDaysAreSeparateAndInclusiveAtDaySeven() {
        val overview = HomeExpiryOverview.from(listOf(
            product("Yesterday", -1), product("Today", 0), product("Tomorrow", 1),
            product("Day seven", 7), product("Day eight", 8)
        ), today)

        assertEquals(1, overview.expiringToday)
        assertEquals(2, overview.nextSevenDays)
        assertEquals(1, overview.expired)
        assertEquals(listOf("Tomorrow", "Day seven"),
            overview.itemsFor(HomeExpiryFilter.NEXT_SEVEN_DAYS).map { it.product.productName })
    }

    @Test
    fun deletedEmptyAndUnreadableProductsDoNotInflateCounts() {
        val overview = HomeExpiryOverview.from(listOf(
            product("Deleted", 0).copy(deletedAt = 1L),
            product("Used up", 0).copy(quantity = 0.0),
            product("No stock", -1).copy(quantity = -1.0),
            product("Unknown date", 0).copy(expiryDate = "not a date"),
            product("In stock", 0).copy(quantity = 12.0)
        ), today)

        assertEquals(1, overview.expiringToday)
        assertEquals(0, overview.nextSevenDays)
        assertEquals(0, overview.expired)
        assertEquals(listOf("In stock"), overview.datedProducts.map { it.product.productName })
        assertEquals(listOf("In stock"), overview.itemsFor(HomeExpiryFilter.USE_FIRST).map { it.product.productName })
    }

    @Test
    fun overviewIncludesEveryProductCategory() {
        val overview = HomeExpiryOverview.from(listOf(
            product("Tablets", 0, "Medicines > Tablets"),
            product("Cream", 3, "Cosmetics > Skincare"),
            product("Cleaner", -1, "Household > Cleaning Supplies")
        ), today)

        assertEquals(1, overview.expiringToday)
        assertEquals(1, overview.nextSevenDays)
        assertEquals(1, overview.expired)
    }

    @Test
    fun useFirstIsCompactAndNeverContainsExpiredProducts() {
        val overview = HomeExpiryOverview.from(listOf(
            product("Later", 5), product("Expired", -1), product("Soon", 2),
            product("Today", 0), product("Tomorrow", 1)
        ), today)

        assertEquals(listOf("Today", "Tomorrow", "Soon"),
            overview.itemsFor(HomeExpiryFilter.USE_FIRST).map { it.product.productName })
        assertTrue(overview.itemsFor(HomeExpiryFilter.USE_FIRST).all { it.daysLeft >= 0 })
    }

    @Test
    fun monthOnlyDatesUseTheLastDayOfTheMonthIncludingLeapYears() {
        val leapDayEve = LocalDate.of(2028, 2, 28)
        val overview = HomeExpiryOverview.from(listOf(
            product("Milk", 0).copy(expiryDate = "02/2028")
        ), leapDayEve)

        assertEquals(0, overview.expiringToday)
        assertEquals(1, overview.nextSevenDays)
        assertEquals(1, overview.datedProducts.single().daysLeft)
    }

    @Test
    fun expiredFilterShowsRecentlyExpiredProductsFirst() {
        val overview = HomeExpiryOverview.from(listOf(
            product("Old", -8), product("Yesterday", -1), product("Today", 0)
        ), today)

        assertEquals(listOf("Yesterday", "Old"),
            overview.itemsFor(HomeExpiryFilter.EXPIRED).map { it.product.productName })
    }
}
