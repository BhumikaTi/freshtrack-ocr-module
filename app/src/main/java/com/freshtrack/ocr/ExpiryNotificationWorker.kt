package com.freshtrack.ocr

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.TaskStackBuilder
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.freshtrack.ocr.auth.HouseholdSession
import com.freshtrack.ocr.auth.InventorySession
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.auth.GuestSession
import com.freshtrack.ocr.auth.SupabaseClientProvider
import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.ui.MainActivity
import com.freshtrack.ocr.ui.ProductDetailsActivity
import com.freshtrack.ocr.ui.ProductListActivity
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import java.time.temporal.ChronoUnit
import java.util.Locale

class ExpiryNotificationWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    override suspend fun doWork(): Result {
        ExpiryNotifier(applicationContext).run()
        return Result.success()
    }
}

class ExpiryNotifier(private val applicationContext: Context) {

    companion object {
        private const val CHANNEL_ID = "expiry_notifications"
        private const val CHANNEL_NAME = "Expiry Reminders"
    }

    suspend fun run() {
        createNotificationChannel()

        val userId = ReminderSettings.activeUserId(applicationContext) ?: run {
            GuestSession.restore(applicationContext)
            withTimeoutOrNull(5000) { SupabaseClientProvider.client.auth.awaitInitialization() }
            CurrentUserProvider.getUserId()
        } ?: return

        val database = ProductDatabase.getDatabase(applicationContext)
        val household = HouseholdSession.cached(applicationContext, userId)
        val products = database.productDao().getAccessibleProducts(userId, household?.id)

        val today = LocalDate.now()
        val defaultNotificationDays = ReminderSettings.days(applicationContext, userId)

        for (product in products) {
            if (product.quantity <= 0.0) continue
            val expiryDate = parseExpiryDate(product.expiryDate) ?: continue

            val daysRemaining = ChronoUnit.DAYS.between(today, expiryDate)
            if (daysRemaining < 0L) continue

            // Use the product's custom reminder if set; otherwise follow the Settings default.
            val targetDays = product.reminderDaysBefore
                ?.takeIf { it >= 0 }
                ?.let { setOf(it) }
                ?: defaultNotificationDays

            if (daysRemaining.toInt() in targetDays) {
                sendExpiryNotification(
                    product = product,
                    daysRemaining = daysRemaining,
                    userId = userId,
                    inventoryLabel = when {
                        product.householdId != null -> household?.name
                            ?.takeIf { household.id == product.householdId && it.isNotBlank() }
                            ?: "Household inventory"
                        household != null -> "Personal"
                        else -> null
                    }
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun sendExpiryNotification(
        product: Product,
        daysRemaining: Long,
        userId: String,
        inventoryLabel: String?
    ) {
        val preferenceKey =
            "notification_${userId}_${product.id}_${product.expiryDate}_$daysRemaining"

        val preferences = applicationContext.getSharedPreferences(
            "ExpiryNotificationPrefs",
            Context.MODE_PRIVATE
        )

        if (preferences.getBoolean(preferenceKey, false)) {
            return
        }

        val message = formatExpiryMessage(product.productName, daysRemaining)

        val notificationId =
            31 * (31 * userId.hashCode() + product.id) + daysRemaining.toInt()

        // Stack MainActivity -> ProductListActivity -> ProductDetailsActivity so Back stays in the app.
        val contentIntent = TaskStackBuilder.create(applicationContext).run {
            addNextIntent(Intent(applicationContext, MainActivity::class.java))
            addNextIntent(Intent(applicationContext, ProductListActivity::class.java))
            addNextIntent(
                Intent(applicationContext, ProductDetailsActivity::class.java)
                    .putExtra("productId", product.id)
                    .putExtra(InventorySession.EXTRA_HOUSEHOLD_ID, product.householdId)
            )
            getPendingIntent(
                notificationId,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        val notification = NotificationCompat.Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(message.removeSuffix("."))
            .setContentText(inventoryLabel)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentIntent)
            .setAutoCancel(true)
            .build()

        if (
            android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                applicationContext,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        NotificationManagerCompat
            .from(applicationContext)
            .notify(notificationId, notification)

        preferences
            .edit()
            .putBoolean(preferenceKey, true)
            .apply()
    }

    private fun formatExpiryMessage(productName: String, daysRemaining: Long): String =
        when {
            daysRemaining == 0L -> "$productName expires today."
            daysRemaining == 1L -> "$productName expires tomorrow."
            daysRemaining >= 365L && daysRemaining % 365L == 0L -> {
                val years = daysRemaining / 365L
                if (years == 1L) "$productName expires in 1 year."
                else "$productName expires in $years years."
            }
            daysRemaining >= 30L && daysRemaining % 30L == 0L -> {
                val months = daysRemaining / 30L
                if (months == 1L) "$productName expires in 1 month."
                else "$productName expires in $months months."
            }
            daysRemaining >= 14L && daysRemaining % 7L == 0L -> {
                val weeks = daysRemaining / 7L
                "$productName expires in $weeks weeks."
            }
            else -> "$productName expires in $daysRemaining days."
        }

    private fun createNotificationChannel() {
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Notifications for products approaching their expiry date"
            }

            val manager = applicationContext.getSystemService(
                Context.NOTIFICATION_SERVICE
            ) as NotificationManager

            manager.createNotificationChannel(channel)
        }
    }

    private fun parseExpiryDate(dateString: String): LocalDate? {
        val cleaned = dateString
            .trim()
            .replace("Sept", "Sep", ignoreCase = true)

        try {
            return LocalDate.parse(cleaned, DateTimeFormatter.ofPattern("dd/MM/yyyy"))
        } catch (_: DateTimeParseException) {
        }

        try {
            return LocalDate.parse(cleaned, DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.ENGLISH))
        } catch (_: DateTimeParseException) {
        }

        try {
            return LocalDate.parse(cleaned, DateTimeFormatter.ofPattern("dd MMMM yyyy", Locale.ENGLISH))
        } catch (_: DateTimeParseException) {
        }

        try {
            val parts = cleaned.split("/")
            if (parts.size == 2) {
                val month = parts[0].toInt()
                val year = parts[1].toInt()
                val firstDay = LocalDate.of(year, month, 1)
                return firstDay.withDayOfMonth(firstDay.lengthOfMonth())
            }
        } catch (_: Exception) {
        }

        try {
            val formatter = DateTimeFormatter.ofPattern("MMM yyyy", Locale.ENGLISH)
            val monthYear = java.time.YearMonth.parse(cleaned, formatter)
            return monthYear.atEndOfMonth()
        } catch (_: DateTimeParseException) {
        }

        return null
    }
}
