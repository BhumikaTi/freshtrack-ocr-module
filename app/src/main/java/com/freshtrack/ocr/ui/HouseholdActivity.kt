package com.freshtrack.ocr.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import com.freshtrack.ocr.R
import com.freshtrack.ocr.auth.ActiveHousehold
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.auth.HouseholdSession
import com.freshtrack.ocr.auth.InventorySession
import com.freshtrack.ocr.auth.SupabaseClientProvider
import com.freshtrack.ocr.data.HouseholdPerson
import com.freshtrack.ocr.data.HouseholdRepository
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.sync.SyncManager
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

class HouseholdActivity : AppCompatActivity() {
    private lateinit var content: LinearLayout
    private val repository by lazy { HouseholdRepository(this) }
    private var home: ActiveHousehold? = null
    private var members = emptyList<HouseholdPerson>()
    private var message: String? = null
    private var busy = false
    private var householdLoaded = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_household)
        content = findViewById(R.id.householdContent)
        restoreCachedHousehold()
        render()
    }

    override fun onResume() {
        super.onResume()
        if (!busy) refresh()
    }

    private fun refresh() = perform {
        SupabaseClientProvider.client.auth.awaitInitialization()
        val userId = SupabaseClientProvider.client.auth.currentUserOrNull()?.id
        if (userId == null) {
            home = null
            members = emptyList()
            householdLoaded = true
            return@perform
        }
        home = repository.refresh()
        householdLoaded = true
        members = if (home == null) emptyList() else repository.members()
        SyncManager.syncAll(applicationContext, userId).getOrThrow()
    }

    private fun perform(action: suspend () -> Unit) {
        if (busy) return
        busy = true
        message = null
        render()
        lifecycleScope.launch {
            try {
                action()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                message = readableError(e)
                val previousHomeId = home?.id
                val previousMembers = members
                restoreCachedHousehold()
                if (home != null && home?.id == previousHomeId && members.isEmpty()) members = previousMembers
                if (members.isEmpty()) members = home?.let { household ->
                    ProductDatabase.getDatabase(this@HouseholdActivity).householdDao()
                        .getMembersForHousehold(household.id).map {
                            HouseholdPerson(it.userId, "Member ${it.userId.take(6)}", it.role, "")
                        }
                }.orEmpty()
            } finally {
                busy = false
                if (!isFinishing) render()
            }
        }
    }

    private fun restoreCachedHousehold() {
        val userId = SupabaseClientProvider.client.auth.currentUserOrNull()?.id
        home = userId?.let { HouseholdSession.cached(this, it) }
        members = home?.let { repository.cachedMembers(requireNotNull(userId), it.id) }.orEmpty()
    }

    private fun render() {
        content.removeAllViews()
        val navigation = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = android.view.Gravity.CENTER_VERTICAL
        }
        content.addView(navigation)
        label(navigation, "‹ Back", 14).apply {
            setTextColor(getColor(R.color.green_primary))
            gravity = android.view.Gravity.CENTER_VERTICAL
            minHeight = dp(48)
            layoutParams = LinearLayout.LayoutParams(0, dp(48), 1f)
            isClickable = true; isFocusable = true
            setOnClickListener { finish() }
        }
        label(navigation, "↻", 23).apply {
            contentDescription = "Refresh household"
            setTextColor(getColor(R.color.green_primary))
            gravity = android.view.Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44))
            isEnabled = !busy; isClickable = true; isFocusable = true
            setOnClickListener { refresh() }
        }
        val userId = SupabaseClientProvider.client.auth.currentUserOrNull()?.id
        val household = home
        // A household that has not loaded yet is different from a confirmed empty account.
        // Never offer Create/Join while the first lookup is pending or has failed.
        if (household == null && !householdLoaded) {
            label(content, "Our Home", 27, true, 18)
            message?.let { label(content, it, 13, top = 12) }
            return
        }
        if (household == null || userId == null) {
            label(content, "Our Home", 27, true, 18)
            label(content, "Share everyday essentials. Personal items stay in your own inventory.", 14, top = 8)
            message?.let { label(content, it, 13, top = 12) }
            if (userId == null) {
                if (!busy) button(content, "Log in or sign up") {
                    startActivity(Intent(this, LoginActivity::class.java))
                }
            } else card { panel ->
                text(panel, "Start a household", 19, true)
                text(panel, "Create a home and invite others. You can belong to one household at a time.")
                button(panel, "Create household") {
                    input("Name your household", "Our Home") { name ->
                        perform { repository.create(name); loadAfterChange() }
                    }
                }
                button(panel, "Join with invite code") {
                    input("Enter invite code", "", true) { code ->
                        perform { repository.join(code); loadAfterChange() }
                    }
                }
            }
            return
        }

        label(content, household.name, 26, true, 18)
        val role = if (household.isOwner) "You are the owner" else "Shared inventory"
        val memberSummary = if (members.isEmpty()) role
            else "${members.size} member${if (members.size == 1) "" else "s"} · $role"
        label(content, memberSummary, 13, top = 4)
        message?.let { label(content, it, 13, top = 8) }
        button(content, "Open household inventory", primary = true) {
            InventorySession.select(this, household.id)
            startActivity(Intent(this, ProductListActivity::class.java))
        }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(18) }

        val invite = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(15), dp(15), dp(15), dp(14))
            background = android.graphics.drawable.GradientDrawable().apply {
                setColor(getColor(R.color.home_overview_week))
                cornerRadius = dp(16).toFloat()
                setStroke(dp(1), getColor(R.color.add_product_border), dp(4).toFloat(), dp(3).toFloat())
            }
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) }
        }
        content.addView(invite)
        label(invite, "INVITE CODE", 10).apply {
            gravity = android.view.Gravity.CENTER
            letterSpacing = 0.12f
        }
        label(invite, household.inviteCode, 21, true, 8).apply {
            gravity = android.view.Gravity.CENTER
            typeface = android.graphics.Typeface.create(android.graphics.Typeface.MONOSPACE, android.graphics.Typeface.BOLD)
            letterSpacing = 0.1f
            maxLines = 1
            androidx.core.widget.TextViewCompat.setAutoSizeTextTypeUniformWithConfiguration(this, 12, 21, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
        }
        pairedButtons(invite, "Copy", "Share", {
            (getSystemService(CLIPBOARD_SERVICE) as ClipboardManager)
                .setPrimaryClip(ClipData.newPlainText("FreshTrack invite code", household.inviteCode))
            android.widget.Toast.makeText(this, "Invite code copied", android.widget.Toast.LENGTH_SHORT).show()
        }, {
            startActivity(Intent.createChooser(Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, "Join ${household.name} on FreshTrack. In Profile → Our Home, choose Join with invite code and enter: ${household.inviteCode}")
            }, "Share household invite"))
        })

        label(content, "MEMBERS", 11, top = 22).apply { letterSpacing = 0.08f }
        divider()
        members.forEach { person ->
            val isMe = person.userId == userId
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = android.view.Gravity.CENTER_VERTICAL
                minimumHeight = dp(60)
                setPadding(0, dp(8), 0, dp(8))
            }
            content.addView(row)
            label(row, person.name.trim().take(1).uppercase().ifBlank { "?" }, 16).apply {
                setTextColor(getColor(R.color.green_primary))
                gravity = android.view.Gravity.CENTER
                background = rounded(R.color.add_product_background, 24)
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
            }
            label(row, person.name + if (isMe) " (you)" else "", 14, true).apply {
                maxLines = 1; ellipsize = android.text.TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(12); marginEnd = dp(6) }
            }
            val owner = person.role == "owner"
            label(row, if (owner) "Owner" else "Member", 10).apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2)
                setTextColor(getColor(if (owner) R.color.on_primary else R.color.green_primary))
                background = rounded(if (owner) R.color.green_primary else R.color.home_overview_week, 14)
                setPadding(dp(9), dp(4), dp(9), dp(4))
            }
            if (household.isOwner && !isMe) {
                label(row, "⋯", 22).apply {
                    contentDescription = "Manage ${person.name}"
                    setTextColor(getColor(R.color.green_primary))
                    gravity = android.view.Gravity.CENTER
                    layoutParams = LinearLayout.LayoutParams(dp(40), dp(44))
                    isClickable = true; isFocusable = true; isEnabled = !busy
                    setOnClickListener { manageMember(person) }
                }
            }
            divider()
        }
        if (household.isOwner) {
            pairedButtons(content, "Rename", "New code", {
                input("Household name", household.name) { name ->
                    perform { repository.manage("rename", name = name); loadAfterChange() }
                }
            }, {
                confirm("Change invite code?", "The old code will stop working. Current members will stay in the household.") {
                    perform { repository.manage("rotate"); loadAfterChange() }
                }
            })
            button(content, "Delete household", danger = true) {
                confirm("Delete ${household.name}?", "This removes the household and its shared products and shopping list for every member. Personal items stay private.", "Delete household") {
                    perform { repository.manage("delete"); loadAfterChange() }
                }
            }.apply { (layoutParams as LinearLayout.LayoutParams).topMargin = dp(16) }
            label(content, "To leave without deleting shared items, transfer ownership first.", 11, top = 16).apply {
                gravity = android.view.Gravity.CENTER
            }
        } else button(content, "Leave household", danger = true) {
            confirm("Leave ${household.name}?", "You will lose access to its shared inventory. Your personal items stay in your account.", "Leave") {
                perform { repository.manage("leave"); loadAfterChange() }
            }
        }
    }

    private fun manageMember(person: HouseholdPerson) {
        MaterialAlertDialogBuilder(this).setTitle(person.name)
            .setItems(arrayOf("Remove member", "Transfer ownership")) { _, choice ->
                if (choice == 0) confirm("Remove ${person.name}?", "They will lose access to this household. Their personal items stay private.") {
                    perform { repository.manage("remove", memberId = person.userId); loadAfterChange() }
                } else confirm("Transfer ownership?", "${person.name} will become the owner. You will remain a member.") {
                    perform { repository.manage("transfer", memberId = person.userId); loadAfterChange() }
                }
            }.setNegativeButton("Cancel", null).show()
    }

    private fun rounded(color: Int, radius: Int) = android.graphics.drawable.GradientDrawable().apply {
        setColor(getColor(color)); cornerRadius = dp(radius).toFloat()
    }

    private fun label(parent: LinearLayout, value: String, size: Int, bold: Boolean = false, top: Int = 0): TextView =
        TextView(this).apply {
            text = value; textSize = size.toFloat()
            setTextColor(getColor(if (bold) R.color.text_primary else R.color.text_secondary))
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(top) }
            parent.addView(this)
        }

    private fun divider() {
        content.addView(View(this).apply {
            setBackgroundColor(getColor(R.color.border_light))
            layoutParams = LinearLayout.LayoutParams(-1, dp(1))
        })
    }

    private fun pairedButtons(parent: LinearLayout, first: String, second: String, onFirst: () -> Unit, onSecond: () -> Unit) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) }
        }
        parent.addView(row)
        button(row, first, click = onFirst).layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(4) }
        button(row, second, click = onSecond).layoutParams = LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginStart = dp(4) }
    }

    private suspend fun loadAfterChange() {
        home = repository.refresh()
        householdLoaded = true
        members = if (home == null) emptyList() else repository.members()
        val userId = requireNotNull(CurrentUserProvider.getUserId())
        SyncManager.syncAll(applicationContext, userId).getOrThrow()
    }

    private fun input(title: String, initial: String, code: Boolean = false, onSave: (String) -> Unit) {
        val field = EditText(this).apply {
            setText(initial)
            setSingleLine(true)
            filters = arrayOf(android.text.InputFilter.LengthFilter(if (code) 64 else 60))
            inputType = if (code) android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                else android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_CAP_WORDS
        }
        val dialog = MaterialAlertDialogBuilder(this).setTitle(title).setView(field)
            .setNegativeButton("Cancel", null).setPositiveButton(if (code) "Join" else "Save", null).create()
        dialog.setOnShowListener {
            dialog.getButton(androidx.appcompat.app.AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val value = field.text.toString().trim()
                if (value.isBlank()) field.error = "Please enter a value."
                else { dialog.dismiss(); onSave(value) }
            }
        }
        dialog.show()
    }

    private fun confirm(title: String, message: String, positive: String = "Continue", onConfirm: () -> Unit) {
        MaterialAlertDialogBuilder(this).setTitle(title).setMessage(message)
            .setNegativeButton("Cancel", null).setPositiveButton(positive) { _, _ -> onConfirm() }.show()
    }

    private fun card(build: (LinearLayout) -> Unit) {
        val panel = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(16), dp(12), dp(16), dp(16)) }
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat(); cardElevation = 0f
            setCardBackgroundColor(getColor(R.color.card_dark)); strokeColor = getColor(R.color.border_light); strokeWidth = dp(1)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) }
            addView(panel)
        }
        content.addView(card)
        build(panel)
    }

    private fun text(parent: LinearLayout, value: String, size: Int = 14, bold: Boolean = false) {
        parent.addView(TextView(this).apply {
            text = value; textSize = size.toFloat()
            setTextColor(getColor(if (bold) R.color.text_primary else R.color.text_secondary))
            if (bold) setTypeface(null, android.graphics.Typeface.BOLD)
            layoutParams = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10); bottomMargin = dp(4) }
        })
    }

    private fun button(parent: LinearLayout, label: String, primary: Boolean = false, danger: Boolean = false, click: () -> Unit): MaterialButton =
        MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            text = label; textSize = 14f; letterSpacing = 0f
            isAllCaps = false; isEnabled = !busy
            setTextColor(getColor(when { primary -> R.color.on_primary; danger -> R.color.error_bright; else -> R.color.green_primary }))
            backgroundTintList = ColorStateList.valueOf(getColor(when { primary -> R.color.green_primary; danger -> R.color.background_dark; else -> R.color.card_dark }))
            strokeColor = ColorStateList.valueOf(if (danger) androidx.core.graphics.ColorUtils.setAlphaComponent(getColor(R.color.error_bright), 110) else getColor(R.color.border_light))
            strokeWidth = if (primary) 0 else dp(1)
            cornerRadius = dp(13)
            insetTop = 0; insetBottom = 0; minWidth = 0; minimumWidth = 0
            elevation = 0f; stateListAnimator = null
            layoutParams = LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) }
            setOnClickListener { click() }; parent.addView(this)
        }

    private fun readableError(error: Exception): String {
        val raw = error.message.orEmpty()
        val known = listOf("already belong", "invalid or has changed", "Leave your current", "Transfer ownership", "Only the household owner", "no longer a household member", "between 1 and 60")
        if (known.any { raw.contains(it, true) }) {
            return raw.lineSequence().firstOrNull { line -> known.any { line.contains(it, true) } }
                ?.removePrefix("Message:")?.trim()?.take(200) ?: "Please refresh and try again."
        }
        return if (raw.contains("PGRST202") || raw.contains("ft_")) "Household setup is not available yet. Please try again later."
        else "Couldn't update the household. Check your internet connection and refresh."
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
