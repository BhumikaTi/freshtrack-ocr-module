package com.freshtrack.ocr.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import java.util.UUID

@Entity(tableName = "shopping_items")
data class ShoppingItem(
    @PrimaryKey(autoGenerate = true)
    val id: Int = 0,
    val itemName: String,
    val quantity: Double = 1.0,
    val quantityUnit: String = "unit",
    val category: String = "Other",
    val isPurchased: Boolean = false,
    val inventoryTransferred: Boolean = false,
    val userId: String = "",
    val syncId: String = UUID.randomUUID().toString(),
    val updatedAt: Long = System.currentTimeMillis(),
    val deletedAt: Long? = null,
    val householdId: String? = null
)