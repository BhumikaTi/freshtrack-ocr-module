package com.freshtrack.ocr.auth

import android.content.Context
import android.content.Intent
import com.freshtrack.ocr.InventoryScope

object InventorySession {
    const val EXTRA_HOUSEHOLD_ID = "inventory_household_id"

    fun fromIntent(context: Context, intent: Intent): InventoryScope {
        val userId = requireNotNull(CurrentUserProvider.getUserId())
        return if (intent.hasExtra(EXTRA_HOUSEHOLD_ID)) InventoryScope(userId, intent.getStringExtra(EXTRA_HOUSEHOLD_ID))
        else current(context, userId)
    }
    private fun prefs(context: Context) = context.applicationContext
        .getSharedPreferences("freshtrack_inventory", Context.MODE_PRIVATE)

    fun current(context: Context, userId: String = requireNotNull(CurrentUserProvider.getUserId())): InventoryScope {
        val household = HouseholdSession.cached(context, userId)
        val selected = prefs(context).getString(userId, null)
        return InventoryScope(userId, household?.id?.takeIf { it == selected })
    }

    fun select(context: Context, householdId: String?) {
        val userId = requireNotNull(CurrentUserProvider.getUserId())
        require(householdId == null || HouseholdSession.cached(context, userId)?.id == householdId)
        prefs(context).edit().apply {
            if (householdId == null) remove(userId) else putString(userId, householdId)
        }.apply()
    }

    fun label(context: Context): String {
        val userId = CurrentUserProvider.getUserId() ?: return "Personal inventory"
        return if (current(context, userId).householdId == null) "Personal inventory"
        else HouseholdSession.cached(context, userId)?.name ?: "Household inventory"
    }
}
