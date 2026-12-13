package com.freshtrack.ocr.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.InputType
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.freshtrack.ocr.AppTheme
import com.freshtrack.ocr.BuildConfig
import com.freshtrack.ocr.R
import com.freshtrack.ocr.ReminderSettings
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.auth.GuestSession
import com.freshtrack.ocr.auth.HouseholdSession
import com.freshtrack.ocr.auth.SupabaseAuthRepository
import com.freshtrack.ocr.auth.SupabaseClientProvider
import com.google.android.material.button.MaterialButton
import com.google.android.material.button.MaterialButtonToggleGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.put
import java.util.Locale
import java.time.LocalTime
import java.time.format.DateTimeFormatter

class ProfileActivity : AppCompatActivity() {
    private var accountId: String? = null
    private var profileName = ""
    private var isGuest = false

    private val notificationPermission = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (!granted) showNotificationSettings()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_profile)
        setupNavigation()
        findViewById<TextView>(R.id.tvThemeValue).setText(
            if (AppTheme.isDarkSelected(this)) R.string.settings_dark else R.string.settings_light
        )

        findViewById<TextView>(R.id.tvAppVersion).text = BuildConfig.VERSION_NAME
        findViewById<View>(R.id.rowAccount).setOnClickListener {
            if (isGuest) openLogin() else if (accountId != null) editName()
        }
        findViewById<View>(R.id.rowReminderDays).setOnClickListener { chooseReminderDays() }
        findViewById<View>(R.id.rowReminderTime).setOnClickListener { chooseReminderTime() }
        findViewById<View>(R.id.rowHousehold).setOnClickListener {
            startActivity(Intent(this, HouseholdActivity::class.java))
        }
        findViewById<View>(R.id.rowDiet).setOnClickListener {
            startActivity(Intent(this, DietProfileActivity::class.java))
        }
        findViewById<View>(R.id.rowLanguage).setOnClickListener {
            explain(R.string.settings_language, R.string.settings_language_message)
        }
        findViewById<View>(R.id.rowTheme).setOnClickListener {
            chooseTheme()
        }
        findViewById<View>(R.id.rowFeedback).setOnClickListener { feedback() }
        findViewById<View>(R.id.rowAbout).setOnClickListener {
            explain(R.string.settings_about, R.string.settings_about_message)
        }
        findViewById<MaterialButton>(R.id.btnProfileLogout).setOnClickListener {
            if (isGuest) openLogin() else confirmLogout()
        }
    }

    override fun onResume() {
        super.onResume()
        loadProfile()
    }

    private fun setupNavigation() {
        findViewById<View>(R.id.navHome).setOnClickListener {
            startActivity(Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            })
            finish()
        }
        findViewById<View>(R.id.navProducts).setOnClickListener {
            startActivity(Intent(this, ProductListActivity::class.java))
        }
        findViewById<View>(R.id.btnNavScan).setOnClickListener {
            startActivity(Intent(this, Barcodescanactivity::class.java))
        }
        findViewById<View>(R.id.navList).setOnClickListener {
            startActivity(Intent(this, ShoppingListActivity::class.java))
        }
        listOf(R.id.navHome, R.id.navProducts, R.id.navList, R.id.navProfile).forEach { id ->
            val selected = id == R.id.navProfile
            val item = findViewById<LinearLayout>(id)
            val color = getColor(if (selected) R.color.green_primary else R.color.text_secondary)
            (item.getChildAt(0) as ImageView).setColorFilter(color)
            (item.getChildAt(1) as TextView).setTextColor(color)
            item.isSelected = selected
        }
    }

    private fun chooseTheme() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_theme)
            .setSingleChoiceItems(
                R.array.settings_theme_options,
                if (AppTheme.isDarkSelected(this)) 1 else 0
            ) { dialog, selected ->
                dialog.dismiss()
                AppTheme.setDark(this, selected == 1)
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .show()
    }

    private fun loadProfile() {
        lifecycleScope.launch {
            try {
                GuestSession.restore(this@ProfileActivity)
                val auth = SupabaseClientProvider.client.auth
                auth.awaitInitialization()
                val user = auth.currentUserOrNull()
                isGuest = user == null && GuestSession.isGuestActive
                accountId = user?.id ?: CurrentUserProvider.GUEST_USER_ID.takeIf { isGuest }
                profileName = if (isGuest) getString(R.string.settings_guest) else {
                    listOf("full_name", "name", "display_name").firstNotNullOfOrNull { key ->
                        (user?.userMetadata?.get(key) as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
                    } ?: getString(R.string.settings_user)
                }
                displayName()
                findViewById<TextView>(R.id.tvProfileEmail).text = if (isGuest) {
                    getString(R.string.settings_guest_hint)
                } else user?.email ?: getString(R.string.settings_signed_in)
                findViewById<MaterialButton>(R.id.btnProfileLogout).setText(
                    if (isGuest) R.string.settings_guest_login else R.string.settings_logout
                )
                refreshHouseholdSummary()
                refreshReminders()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast(R.string.settings_profile_load_failed)
            }
        }
    }

    private fun refreshHouseholdSummary() {
        val household = accountId?.let { HouseholdSession.cached(this@ProfileActivity, it) }
        findViewById<TextView>(R.id.tvHouseholdName).text = household?.name ?: getString(R.string.settings_our_home)
        findViewById<TextView>(R.id.tvHouseholdHint).text = when {
            isGuest -> "Log in to share an inventory"
            household != null -> "Shared products and shopping list"
            else -> "Keep essentials together with your household"
        }
        findViewById<TextView>(R.id.tvHouseholdValue).text = if (household == null) "Create or join ›" else "Manage ›"
    }

    private fun displayName() {
        findViewById<TextView>(R.id.tvProfileName).text = profileName
        findViewById<TextView>(R.id.tvProfileInitial).text =
            profileName.trim().take(1).uppercase(Locale.getDefault())
    }

    private fun editName() {
        val input = inputField(getString(R.string.settings_name), profileName, false)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_edit_profile)
            .setView(input)
            .setNegativeButton(R.string.settings_cancel, null)
            .setPositiveButton(R.string.settings_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty()) {
                    input.error = getString(R.string.settings_name_required)
                    return@setOnClickListener
                }
                val save = dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE)
                save.isEnabled = false
                lifecycleScope.launch {
                    try {
                        val auth = SupabaseClientProvider.client.auth
                        val user = auth.currentUserOrNull() ?: return@launch
                        withContext(Dispatchers.IO) {
                            auth.updateUser {
                                data = buildJsonObject {
                                    user.userMetadata?.forEach { (key, value) -> put(key, value) }
                                    put("full_name", name)
                                }
                            }
                        }
                        profileName = name
                        displayName()
                        dialog.dismiss()
                        toast(R.string.settings_name_saved)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        toast(R.string.settings_profile_save_failed)
                    } finally {
                        save.isEnabled = true
                    }
                }
            }
        }
        dialog.show()
    }

    private fun refreshReminders() {
        val userId = accountId ?: return
        val count = ReminderSettings.days(this, userId).size
        findViewById<TextView>(R.id.tvReminderCount).text = if (count == 0) {
            getString(R.string.settings_reminders_off)
        } else getString(R.string.settings_active, count)
        val time = LocalTime.of(
            ReminderSettings.hour(this, userId),
            ReminderSettings.minute(this, userId)
        ).format(DateTimeFormatter.ofPattern("h:mm a", Locale.ENGLISH))
        findViewById<TextView>(R.id.tvReminderTime).text = getString(R.string.settings_time_value, time)
    }

    private fun chooseReminderDays(
        initialSelected: Set<Int>? = null,
        extraOptions: Set<Int> = emptySet()
    ) {
        val userId = accountId ?: return
        val selected = (initialSelected ?: ReminderSettings.days(this, userId)).toMutableSet()
        val allDays = (ReminderSettings.availableDays + selected + extraOptions)
            .distinct()
            .sortedDescending()
        val labels = allDays.map { ReminderSettings.formatDayLabel(it) }.toTypedArray()
        val checked = allDays.map { it in selected }.toBooleanArray()

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_notify_before)
            .setMultiChoiceItems(labels, checked) { _, index, enabled ->
                val day = allDays[index]
                if (enabled) selected.add(day) else selected.remove(day)
            }
            .setNeutralButton("+ Custom") { _, _ ->
                showCustomReminderDialog(selected, allDays.toSet())
            }
            .setNegativeButton(R.string.settings_cancel, null)
            .setPositiveButton(R.string.settings_save) { _, _ ->
                ReminderSettings.saveDays(this, userId, selected)
                refreshReminders()
                if (selected.isNotEmpty()) checkNotificationPermission()
            }
            .show()
    }

    private fun showCustomReminderDialog(
        currentSelected: MutableSet<Int>,
        currentOptions: Set<Int>
    ) {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(8))
        }

        val prompt = TextView(this).apply {
            text = "Notify me how long before expiry?"
            textSize = 14f
        }

        val numberInput = EditText(this).apply {
            hint = "e.g. 14"
            inputType = InputType.TYPE_CLASS_NUMBER
            isSingleLine = true
            textSize = 16f
            setPadding(0, dp(12), 0, dp(12))
        }

        val radioTint = ColorStateList.valueOf(getColor(R.color.green_primary))

        val rbDays = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Days before"
            buttonTintList = radioTint
        }
        val rbWeeks = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Weeks before"
            buttonTintList = radioTint
        }
        val rbMonths = RadioButton(this).apply {
            id = View.generateViewId()
            text = "Months before"
            buttonTintList = radioTint
        }

        val unitGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
            setPadding(0, dp(8), 0, 0)
            addView(rbDays)
            addView(rbWeeks)
            addView(rbMonths)
            check(rbDays.id)
        }

        container.addView(prompt)
        container.addView(numberInput)
        container.addView(unitGroup)

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Add custom reminder")
            .setView(container)
            .setNegativeButton(R.string.settings_cancel) { _, _ ->
                chooseReminderDays(currentSelected, currentOptions)
            }
            .setOnCancelListener {
                chooseReminderDays(currentSelected, currentOptions)
            }
            .setPositiveButton("Add", null)
            .create()

        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val amount = numberInput.text.toString().trim().toIntOrNull()
                if (amount == null || amount < 1) {
                    numberInput.error = "Enter a number of at least 1"
                    return@setOnClickListener
                }

                val multiplier = when (unitGroup.checkedRadioButtonId) {
                    rbWeeks.id -> 7
                    rbMonths.id -> 30
                    else -> 1
                }

                val totalDays = amount.toLong() * multiplier
                if (totalDays > ReminderSettings.MAX_CUSTOM_DAYS) {
                    numberInput.error = "Maximum reminder is 10 years"
                    return@setOnClickListener
                }

                val daysValue = totalDays.toInt()
                currentSelected.add(daysValue)
                dialog.dismiss()
                chooseReminderDays(currentSelected, currentOptions + daysValue)
            }
        }

        dialog.show()
    }

    private fun chooseReminderTime() {
        val userId = accountId ?: return
        val content = layoutInflater.inflate(R.layout.dialog_reminder_time, null)
        val hourInput = content.findViewById<EditText>(R.id.inputReminderHour)
        val minuteInput = content.findViewById<EditText>(R.id.inputReminderMinute)
        val period = content.findViewById<MaterialButtonToggleGroup>(R.id.reminderPeriod)
        val error = content.findViewById<TextView>(R.id.tvReminderTimeError)
        val savedHour = ReminderSettings.hour(this, userId)
        hourInput.setText((savedHour % 12).let { if (it == 0) 12 else it }.toString())
        minuteInput.setText(String.format(Locale.ROOT, "%02d", ReminderSettings.minute(this, userId)))
        period.check(if (savedHour < 12) R.id.btnReminderAm else R.id.btnReminderPm)
        val checkedStates = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        listOf(R.id.btnReminderAm, R.id.btnReminderPm).forEach { id ->
            content.findViewById<MaterialButton>(id).apply {
                backgroundTintList = ColorStateList(
                    checkedStates, intArrayOf(getColor(R.color.green_primary), Color.TRANSPARENT)
                )
                setTextColor(ColorStateList(
                    checkedStates, intArrayOf(getColor(R.color.on_primary), getColor(R.color.green_primary))
                ))
            }
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setBackground(ColorDrawable(Color.TRANSPARENT))
            .setBackgroundInsetStart(0)
            .setBackgroundInsetEnd(0)
            .setBackgroundInsetTop(0)
            .setBackgroundInsetBottom(0)
            .setView(content)
            .create()
        fun saveTime() {
            val hour = hourInput.text.toString().toIntOrNull()
            val minute = minuteInput.text.toString().toIntOrNull()
            if (hour == null || hour !in 1..12 || minute == null || minute !in 0..59) {
                error.setText(R.string.settings_time_invalid)
                error.visibility = View.VISIBLE
                (if (hour == null || hour !in 1..12) hourInput else minuteInput).requestFocus()
                return
            }
            val hourOfDay = hour % 12 + if (period.checkedButtonId == R.id.btnReminderPm) 12 else 0
            ReminderSettings.saveTime(this, userId, hourOfDay, minute)
            refreshReminders()
            dialog.dismiss()
        }
        content.findViewById<View>(R.id.btnReminderCancel).setOnClickListener { dialog.dismiss() }
        content.findViewById<View>(R.id.btnReminderSave).setOnClickListener { saveTime() }
        minuteInput.setOnEditorActionListener { _, action, _ ->
            if (action == EditorInfo.IME_ACTION_DONE) {
                saveTime()
                true
            } else false
        }
        dialog.window?.setSoftInputMode(
            WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
                WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        )
        dialog.show()
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            setLayout(
                minOf(dp(268), resources.displayMetrics.widthPixels - dp(32)),
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
    }

    private fun checkNotificationPermission() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else if (!NotificationManagerCompat.from(this).areNotificationsEnabled()) {
            showNotificationSettings()
        }
    }

    private fun showNotificationSettings() {
        MaterialAlertDialogBuilder(this)
            .setMessage(R.string.settings_notifications_blocked)
            .setNegativeButton(R.string.settings_cancel, null)
            .setPositiveButton(R.string.settings_open_system) { _, _ ->
                startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            }
            .show()
    }

    private fun feedback() {
        val input = inputField(getString(R.string.settings_feedback_hint), "", true)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_feedback)
            .setView(input)
            .setNegativeButton(R.string.settings_cancel, null)
            .setPositiveButton(R.string.settings_share, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val text = input.text.toString().trim()
                if (text.isEmpty()) {
                    input.error = getString(R.string.settings_feedback_empty)
                    return@setOnClickListener
                }
                try {
                    startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                        type = "text/plain"
                        putExtra(Intent.EXTRA_SUBJECT, getString(R.string.settings_feedback_subject))
                        putExtra(Intent.EXTRA_TEXT, "$text\n\nFreshTrack ${BuildConfig.VERSION_NAME}")
                    }, getString(R.string.settings_feedback_share)))
                    dialog.dismiss()
                } catch (_: ActivityNotFoundException) {
                    toast(R.string.settings_no_share_app)
                }
            }
        }
        dialog.show()
    }

    private fun inputField(hint: String, value: String, multiline: Boolean) = EditText(this).apply {
        this.hint = hint
        setText(value)
        inputType = InputType.TYPE_CLASS_TEXT or if (multiline) {
            InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
        } else InputType.TYPE_TEXT_FLAG_CAP_WORDS
        setSingleLine(!multiline)
        if (multiline) minLines = 3
        val padding = dp(24)
        setPadding(padding, padding / 2, padding, padding / 2)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    private fun confirmLogout() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_logout_question)
            .setMessage(R.string.settings_logout_message)
            .setNegativeButton(R.string.settings_cancel, null)
            .setPositiveButton(R.string.settings_logout) { _, _ -> logout() }
            .show()
    }

    private fun logout() {
        val button = findViewById<MaterialButton>(R.id.btnProfileLogout)
        button.isEnabled = false
        lifecycleScope.launch {
            try {
                ReminderSettings.cancelAll(this@ProfileActivity)
                HouseholdSession.clear(this@ProfileActivity)
                withContext(Dispatchers.IO) { SupabaseAuthRepository().logout() }
                GuestSession.clear(this@ProfileActivity)
                startActivity(Intent(this@ProfileActivity, WelcomeActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                })
                finish()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                toast(R.string.settings_logout_failed)
                button.isEnabled = true
            }
        }
    }

    private fun openLogin() {
        startActivity(Intent(this, LoginActivity::class.java))
    }

    private fun explain(title: Int, message: Int) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
            .setPositiveButton(R.string.settings_done, null).show()
    }

    private fun toast(message: Int) = Toast.makeText(this, message, Toast.LENGTH_LONG).show()
}
