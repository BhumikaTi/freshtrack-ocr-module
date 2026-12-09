package com.freshtrack.ocr

import com.freshtrack.ocr.data.Product
import java.time.LocalDate
import java.time.temporal.ChronoUnit

enum class HomeExpiryFilter { USE_FIRST, TODAY, NEXT_SEVEN_DAYS, EXPIRED }

data class HomeExpiryItem(val product: Product, val daysLeft: Int)

/** The overview counts products, not individual units. Today is separate from the next 7 days. */
data class HomeExpiryOverview(
    val datedProducts: List<HomeExpiryItem>,
    val useFirst: List<HomeExpiryItem>
) {
    val expiringToday: Int get() = datedProducts.count { it.daysLeft == 0 }
    val nextSevenDays: Int get() = datedProducts.count { it.daysLeft in 1..7 }
    val expired: Int get() = datedProducts.count { it.daysLeft < 0 }

    fun itemsFor(filter: HomeExpiryFilter): List<HomeExpiryItem> = when (filter) {
        HomeExpiryFilter.USE_FIRST -> useFirst.take(3)
        HomeExpiryFilter.TODAY -> datedProducts.filter { it.daysLeft == 0 }
            .sortedBy { it.product.productName.lowercase() }
        HomeExpiryFilter.NEXT_SEVEN_DAYS -> datedProducts.filter { it.daysLeft in 1..7 }
            .sortedWith(compareBy<HomeExpiryItem> { it.daysLeft }.thenBy { it.product.productName.lowercase() })
        HomeExpiryFilter.EXPIRED -> datedProducts.filter { it.daysLeft < 0 }
            .sortedWith(compareByDescending<HomeExpiryItem> { it.daysLeft }.thenBy { it.product.productName.lowercase() })
    }

    companion object {
        fun from(products: List<Product>, today: LocalDate = LocalDate.now()): HomeExpiryOverview {
            val active = products.filter { it.deletedAt == null && it.quantity > 0.0 }
            val dated = active.mapNotNull { product ->
                val date = UseFirstSelector.parseExpiry(product.expiryDate) ?: return@mapNotNull null
                HomeExpiryItem(product, ChronoUnit.DAYS.between(today, date).toInt())
            }
            // Keep the app's existing Use First selection and priority rules.
            val useFirst = UseFirstSelector.select(active, today).useFirst.map {
                HomeExpiryItem(it.product, it.daysLeft)
            }
            return HomeExpiryOverview(dated, useFirst)
        }
    }
}
