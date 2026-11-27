package com.freshtrack.ocr.ui

import java.text.SimpleDateFormat
import java.time.LocalDate
import java.time.YearMonth
import java.time.ZoneId
import java.time.temporal.ChronoUnit
import java.util.Locale

/**
 * One place to read expiry dates and work out days left.
 * Understands the new dd/MM/yyyy format and older formats saved before.
 */
object ExpiryStatus {

    private const val SOON_DAYS = 7L

    // Full dates. The first format that parses wins.
    private val fullDateFormats = listOf(
        "dd/MM/yyyy",
        "d/M/yyyy",
        "dd-MM-yyyy",
        "d-M-yyyy",
        "dd.MM.yyyy",
        "d.M.yyyy",
        "dd MMMM yyyy",
        "d MMMM yyyy",
        "dd MMM yyyy",
        "d MMM yyyy",
        "dd MMM, yyyy",
        "d MMM, yyyy"
    )

    // Month-only dates. These use the last day of that month.
    private val monthOnlyFormats = listOf(
        "MM/yyyy",
        "M/yyyy",
        "MM-yyyy",
        "M-yyyy",
        "MMM yyyy",
        "MMMM yyyy",
        "MMM-yyyy",
        "MMMM-yyyy",
        "MMM/yyyy",
        "MMMM/yyyy",
        "MMM yy",
        "MMMM yy",
        "MM/yy",
        "M/yy"
    )

    /** Returns the expiry date, or null if the text is not in a known format. */
    fun parse(text: String): LocalDate? {
        val value = text.trim()
        if (value.isEmpty()) return null

        for (format in fullDateFormats) {
            tryParse(value, format)?.let { return it }
        }

        for (format in monthOnlyFormats) {
            val date = tryParse(value, format) ?: continue
            return YearMonth.from(date).atEndOfMonth()
        }

        return null
    }

    /** Days from today until expiry. Negative means already expired. */
    fun daysLeft(text: String): Long? {
        val expiry = parse(text) ?: return null
        return ChronoUnit.DAYS.between(LocalDate.now(), expiry)
    }

    /** Status label used on the Product List cards. */
    fun statusOf(text: String): String {
        val days = daysLeft(text) ?: return "Status unavailable"

        return when {
            days < 0L -> "Expired"
            days == 0L -> "Expires today"
            days <= SOON_DAYS -> "Expires soon — $days days left"
            else -> "Fresh — $days days left"
        }
    }

    /** Short text used on the Product Details screen. */
    fun daysRemainingText(text: String): String {
        val days = daysLeft(text) ?: return "Status unavailable"

        return when {
            days < 0L -> "Expired"
            days == 0L -> "Expires today"
            else -> "$days days left"
        }
    }

    private fun tryParse(value: String, pattern: String): LocalDate? {
        return try {
            val formatter = SimpleDateFormat(pattern, Locale.ENGLISH).apply {
                isLenient = false
            }
            val date = formatter.parse(value) ?: return null
            date.toInstant().atZone(ZoneId.systemDefault()).toLocalDate()
        } catch (e: Exception) {
            null
        }
    }
}