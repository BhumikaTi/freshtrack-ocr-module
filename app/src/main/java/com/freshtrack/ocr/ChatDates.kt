package com.freshtrack.ocr

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter

object ChatDates {
    private val DISPLAY = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    fun format(date: LocalDate): String = date.format(DISPLAY)

    fun parse(text: String, today: LocalDate = LocalDate.now()): LocalDate? {
        var t = text.lowercase()
            .replace(Regex("[?!,]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removeSuffix(".")
            .trim()
        t = t.replace(Regex("^(?:on|by|in|is|at|the|around|about|exactly)\\s+"), "")
            .replace(Regex("^(?:on|by|is)\\s+"), "")
            .trim()
        if (t.isEmpty()) return null

        when (t) {
            "today", "aaj", "now" -> return today
            "tomorrow", "tmrw", "tmr", "tom", "kal" -> return today.plusDays(1)
            "day after tomorrow", "day after", "the day after tomorrow", "parso", "parson", "parsoon" ->
                return today.plusDays(2)
            "next week", "agle hafte", "agle hafta", "next hafte" -> return today.plusWeeks(1)
            "next month", "agle mahine", "agle mahina" -> return today.plusMonths(1)
            "end of month", "end of this month", "month end", "mahine ke end me" ->
                return today.withDayOfMonth(today.lengthOfMonth())
            "end of next month" ->
                return today.plusMonths(1).let { it.withDayOfMonth(it.lengthOfMonth()) }
        }

        Regex("""^(?:in\s+)?(\d{1,3})\s*(days?|d|din|weeks?|w|hafte|hafta|months?|mahine|mahina|years?|saal)(?:\s+(?:later|baad|from now|se))?$""")
            .find(t)?.let { m ->
                val n = m.groupValues[1].toLong()
                return when (m.groupValues[2]) {
                    "day", "days", "d", "din" -> today.plusDays(n)
                    "week", "weeks", "w", "hafte", "hafta" -> today.plusWeeks(n)
                    "month", "months", "mahine", "mahina" -> today.plusMonths(n)
                    else -> today.plusYears(n)
                }
            }

        Regex("""^(?:next\s+|this\s+|coming\s+)?(monday|tuesday|wednesday|thursday|friday|saturday|sunday)$""")
            .find(t)?.let { m ->
                val target = DayOfWeek.valueOf(m.groupValues[1].uppercase())
                var d = today.plusDays(1)
                while (d.dayOfWeek != target) d = d.plusDays(1)
                return d
            }

        if (Regex("\\d").containsMatchIn(t) || Regex("jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec").containsMatchIn(t)) {
            return UseFirstSelector.parseExpiry(t)
        }
        return null
    }
}