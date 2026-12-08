package com.freshtrack.ocr

import android.content.Context
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import com.freshtrack.ocr.auth.CurrentUserProvider
import java.time.Duration
import java.time.ZonedDateTime
import java.util.concurrent.TimeUnit

object ReminderSettings {
    private const val WORK_NAME = "expiry_notification_work"
    const val MAX_CUSTOM_DAYS = 3650
    val availableDays = listOf(7, 3, 1, 0)

    private fun prefs(context: Context, userId: String) =
        context.getSharedPreferences("freshtrack_reminders_$userId", Context.MODE_PRIVATE)

    fun days(context: Context, userId: String): Set<Int> =
        prefs(context, userId).getStringSet("days", setOf("7", "3", "1", "0"))
            .orEmpty()
            .mapNotNull { it.toIntOrNull() }
            .filter { it in 0..MAX_CUSTOM_DAYS }
            .toSet()

    fun hour(context: Context, userId: String): Int =
        prefs(context, userId).getInt("hour", 9).coerceIn(0, 23)

    fun minute(context: Context, userId: String): Int =
        prefs(context, userId).getInt("minute", 0).coerceIn(0, 59)

    fun saveDays(context: Context, userId: String, days: Set<Int>) {
        val valid = days.filter { it in 0..MAX_CUSTOM_DAYS }.map { it.toString() }.toSet()
        prefs(context, userId).edit().putStringSet("days", valid).apply()
        schedule(context)
    }

    fun saveTime(context: Context, userId: String, hour: Int, minute: Int) {
        prefs(context, userId).edit().putInt("hour", hour).putInt("minute", minute).apply()
        schedule(context)
    }

    fun formatDayLabel(days: Int): String = when {
        days == 0 -> "On the expiry date"
        days == 1 -> "1 day before"
        days >= 365 && days % 365 == 0 -> {
            val years = days / 365
            if (years == 1) "1 year before" else "$years years before"
        }
        days >= 30 && days % 30 == 0 -> {
            val months = days / 30
            if (months == 1) "1 month before" else "$months months before"
        }
        days >= 14 && days % 7 == 0 -> {
            val weeks = days / 7
            "$weeks weeks before"
        }
        else -> "$days days before"
    }

    internal fun nextRunAt(now: ZonedDateTime, hour: Int, minute: Int): ZonedDateTime {
        val today = now.withHour(hour).withMinute(minute).withSecond(0).withNano(0)
        return if (today.isAfter(now)) today else today.plusDays(1)
    }

    private fun schedulePrefs(context: Context) =
        context.getSharedPreferences("freshtrack_reminder_schedule", Context.MODE_PRIVATE)

    fun activeUserId(context: Context): String? =
        schedulePrefs(context).getString("user_id", null)?.takeIf { it.isNotBlank() }

    fun rearm(context: Context) {
        val userId = activeUserId(context) ?: return
        ExpiryAlarm.arm(context, hour(context, userId), minute(context, userId))
    }

    fun cancelAll(context: Context) {
        val app = context.applicationContext
        ExpiryAlarm.cancel(app)
        WorkManager.getInstance(app).cancelUniqueWork(WORK_NAME)
        schedulePrefs(app).edit().remove("user_id").remove("signature").apply()
    }

    fun schedule(context: Context) {
        val userId = CurrentUserProvider.getUserId() ?: return
        val manager = WorkManager.getInstance(context.applicationContext)
        schedulePrefs(context).edit().putString("user_id", userId).apply()
        val hour = hour(context, userId)
        val minute = minute(context, userId)
        ExpiryAlarm.arm(context, hour, minute)
        val signature = "$userId:$hour:$minute"
        val schedulingPrefs = context.getSharedPreferences("freshtrack_reminder_schedule", Context.MODE_PRIVATE)
        val changed = schedulingPrefs.getString("signature", null) != signature
        val now = ZonedDateTime.now()
        val request = PeriodicWorkRequestBuilder<ExpiryNotificationWorker>(1, TimeUnit.DAYS)
            .setInitialDelay(Duration.between(now, nextRunAt(now, hour, minute)).toMillis(), TimeUnit.MILLISECONDS)
            .build()
        manager.enqueueUniquePeriodicWork(
            WORK_NAME,
            if (changed) ExistingPeriodicWorkPolicy.CANCEL_AND_REENQUEUE else ExistingPeriodicWorkPolicy.KEEP,
            request
        )
        schedulingPrefs.edit().putString("signature", signature).apply()
    }
}