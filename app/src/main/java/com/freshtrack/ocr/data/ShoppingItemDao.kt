package com.freshtrack.ocr.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

@Dao
interface ShoppingItemDao {

    @Insert
    suspend fun insertItem(item: ShoppingItem)

    @Query("""
        SELECT * FROM shopping_items
        WHERE userId = :userId AND deletedAt IS NULL
        ORDER BY isPurchased ASC, id DESC
    """)
    suspend fun getAllItems(userId: String): List<ShoppingItem>

    @Query("""
        SELECT * FROM shopping_items
        WHERE userId = :userId AND deletedAt IS NULL
        ORDER BY isPurchased ASC, id DESC
        LIMIT 2
    """)
    suspend fun getRecentItems(userId: String): List<ShoppingItem>

    @Query("""
        SELECT * FROM shopping_items
        WHERE id = :itemId AND userId = :userId AND deletedAt IS NULL
        LIMIT 1
    """)
    suspend fun getItemById(itemId: Int, userId: String): ShoppingItem?

    @Update
    suspend fun updateItem(item: ShoppingItem)

    @Query("DELETE FROM shopping_items WHERE id = :itemId AND userId = :userId")
    suspend fun deleteItemById(itemId: Int, userId: String)

    // Moves guest shopping items to a logged-in user after login.
    // updatedAt is set so the sync picks these rows up.
    @Query("""
        UPDATE shopping_items
        SET userId = :newUserId, updatedAt = :timestamp
        WHERE userId = :guestId
    """)
    suspend fun moveGuestItems(newUserId: String, guestId: String, timestamp: Long)

    // --- Duplicate Check ---

    @Query("""
        SELECT * FROM shopping_items
        WHERE userId = :userId
          AND deletedAt IS NULL
          AND isPurchased = 0
          AND LOWER(TRIM(itemName)) = LOWER(TRIM(:name)) COLLATE NOCASE
        ORDER BY id DESC
    """)
    suspend fun findActiveUnpurchasedItemsByName(
        userId: String,
        name: String
    ): List<ShoppingItem>

    // --- Sync Helpers ---

    @Query("SELECT * FROM shopping_items WHERE syncId = :syncId LIMIT 1")
    suspend fun getItemBySyncId(syncId: String): ShoppingItem?

    @Query("SELECT * FROM shopping_items WHERE userId = :userId AND householdId IS NULL")
    suspend fun getAllItemsIncludingDeleted(userId: String): List<ShoppingItem>

    @Query("""
        UPDATE shopping_items
        SET deletedAt = :timestamp, updatedAt = :timestamp
        WHERE id = :itemId AND userId = :userId
    """)
    suspend fun softDeleteItemById(itemId: Int, userId: String, timestamp: Long)

    // --- Personal vs. Household Scoped Queries ---

    @Query("""
        SELECT * FROM shopping_items
        WHERE userId = :userId AND householdId IS NULL AND deletedAt IS NULL
        ORDER BY isPurchased ASC, id DESC
    """)
    suspend fun getPersonalItems(userId: String): List<ShoppingItem>

    @Query("""
        SELECT * FROM shopping_items
        WHERE householdId = :householdId AND deletedAt IS NULL
        ORDER BY isPurchased ASC, id DESC
    """)
    suspend fun getHouseholdItems(householdId: String): List<ShoppingItem>

    @Query("""
        SELECT * FROM shopping_items
        WHERE userId = :userId AND householdId IS NULL AND deletedAt IS NULL
        ORDER BY isPurchased ASC, id DESC
        LIMIT 2
    """)
    suspend fun getRecentPersonalItems(userId: String): List<ShoppingItem>

    @Query("""
        SELECT * FROM shopping_items
        WHERE householdId = :householdId AND deletedAt IS NULL
        ORDER BY isPurchased ASC, id DESC
        LIMIT 2
    """)
    suspend fun getRecentHouseholdItems(householdId: String): List<ShoppingItem>

    @Query("""
        SELECT * FROM shopping_items
        WHERE id = :itemId AND householdId = :householdId AND deletedAt IS NULL
        LIMIT 1
    """)
    suspend fun getHouseholdItemById(itemId: Int, householdId: String): ShoppingItem?

    @Query("""
        SELECT * FROM shopping_items
        WHERE userId = :userId
          AND householdId IS NULL
          AND deletedAt IS NULL
          AND isPurchased = 0
          AND LOWER(TRIM(itemName)) = LOWER(TRIM(:name)) COLLATE NOCASE
        ORDER BY id DESC
    """)
    suspend fun findActiveUnpurchasedPersonalItemsByName(
        userId: String,
        name: String
    ): List<ShoppingItem>

    @Query("""
        SELECT * FROM shopping_items
        WHERE householdId = :householdId
          AND deletedAt IS NULL
          AND isPurchased = 0
          AND LOWER(TRIM(itemName)) = LOWER(TRIM(:name)) COLLATE NOCASE
        ORDER BY id DESC
    """)
    suspend fun findActiveUnpurchasedHouseholdItemsByName(
        householdId: String,
        name: String
    ): List<ShoppingItem>

    @Query("""
        UPDATE shopping_items
        SET deletedAt = :timestamp, updatedAt = :timestamp
        WHERE id = :itemId AND householdId = :householdId
    """)
    suspend fun softDeleteHouseholdItemById(
        itemId: Int,
        householdId: String,
        timestamp: Long
    )

    @Query("SELECT * FROM shopping_items WHERE householdId = :householdId")
    suspend fun getAllHouseholdItemsIncludingDeleted(householdId: String): List<ShoppingItem>

    @Query("DELETE FROM shopping_items WHERE householdId = :householdId")
    suspend fun clearHouseholdCache(householdId: String)
}
