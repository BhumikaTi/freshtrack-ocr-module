package com.freshtrack.ocr.ui

import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.auth.HouseholdSession
import com.freshtrack.ocr.auth.InventorySession
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

object InventoryScopePicker {
    fun bind(activity: AppCompatActivity, button: MaterialButton, onChanged: () -> Unit) {
        button.text = "${InventorySession.label(activity)}  ▾"
        button.setOnClickListener {
            val userId = CurrentUserProvider.getUserId()
            if (userId == null || userId == CurrentUserProvider.GUEST_USER_ID) {
                MaterialAlertDialogBuilder(activity)
                    .setTitle("Share with your household")
                    .setMessage("Log in or sign up to create or join a household. Your personal items stay separate.")
                    .setPositiveButton("Log in") { _, _ ->
                        activity.startActivity(Intent(activity, LoginActivity::class.java))
                    }.setNegativeButton("Cancel", null).show()
                return@setOnClickListener
            }
            val household = HouseholdSession.cached(activity, userId)
            val choices = if (household == null) arrayOf("Personal inventory", "Create or join a household")
                else arrayOf("Personal inventory", household.name, "Manage household")
            MaterialAlertDialogBuilder(activity)
                .setTitle("Choose inventory")
                .setSingleChoiceItems(choices,
                    if (InventorySession.current(activity).householdId == null) 0 else 1
                ) { dialog, which ->
                    dialog.dismiss()
                    if (which == choices.lastIndex) {
                        activity.startActivity(Intent(activity, HouseholdActivity::class.java))
                    } else {
                        InventorySession.select(activity, if (which == 0) null else household?.id)
                        bind(activity, button, onChanged)
                        onChanged()
                    }
                }.setNegativeButton("Cancel", null).show()
        }
    }
}
