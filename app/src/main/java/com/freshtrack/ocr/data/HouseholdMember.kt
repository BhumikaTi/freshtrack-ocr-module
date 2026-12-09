package com.freshtrack.ocr.data

import androidx.room.Entity

@Entity(
    tableName = "household_members",
    primaryKeys = ["householdId", "userId"]
)
data class HouseholdMember(
    val householdId: String,
    val userId: String,
    val role: String = "member",
    val joinedAt: Long = System.currentTimeMillis()
)