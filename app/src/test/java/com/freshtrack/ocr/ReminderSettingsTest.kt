package com.freshtrack.ocr

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZonedDateTime

class ReminderSettingsTest {
    @Test
    fun beforeChosenTimeSchedulesToday() {
        val now = ZonedDateTime.parse("2026-12-02T08:30:00+05:30[Asia/Kolkata]")
        assertEquals(now.withHour(9).withMinute(0), ReminderSettings.nextRunAt(now, 9, 0))
    }

    @Test
    fun atChosenTimeSchedulesTomorrow() {
        val now = ZonedDateTime.parse("2026-12-02T09:00:00+05:30[Asia/Kolkata]")
        assertEquals(now.plusDays(1), ReminderSettings.nextRunAt(now, 9, 0))
    }

    @Test
    fun nextDayKeepsLocalTimeAcrossDaylightSaving() {
        val now = ZonedDateTime.parse("2026-03-07T10:00:00-05:00[America/New_York]")
        val expected = ZonedDateTime.parse("2026-03-08T09:00:00-04:00[America/New_York]")
        assertEquals(expected, ReminderSettings.nextRunAt(now, 9, 0))
    }
}
