package com.freshtrack.ocr

/** Personal rows have no household; shared rows belong to exactly one household. */
data class InventoryScope(val userId: String, val householdId: String? = null) {
    fun contains(ownerId: String, rowHouseholdId: String?): Boolean =
        if (householdId == null) ownerId == userId && rowHouseholdId == null
        else rowHouseholdId == householdId
}
