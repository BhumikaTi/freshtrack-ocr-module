package com.freshtrack.ocr

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.data.ShoppingItem
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class InventoryDatabaseTest {
    private lateinit var db: ProductDatabase

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(
            InstrumentationRegistry.getInstrumentation().targetContext, ProductDatabase::class.java
        ).build()
    }

    @After fun close() = db.close()

    private suspend fun seed() {
        listOf(
            Product(productName = "Personal", expiryDate = "12/2027", rawOcrText = "", userId = "alice"),
            Product(productName = "Other personal", expiryDate = "12/2027", rawOcrText = "", userId = "bob"),
            Product(productName = "Shared Alice", expiryDate = "12/2027", rawOcrText = "", userId = "alice", householdId = "home"),
            Product(productName = "Shared Bob", expiryDate = "12/2027", rawOcrText = "", userId = "bob", householdId = "home"),
            Product(productName = "Other home", expiryDate = "12/2027", rawOcrText = "", userId = "alice", householdId = "other"),
            Product(productName = "Deleted", expiryDate = "12/2027", rawOcrText = "", userId = "alice", householdId = "home", deletedAt = 1L)
        ).forEach { db.productDao().insertProduct(it) }
    }

    @Test fun personalAndHouseholdListsStaySeparate() = runBlocking {
        seed()
        val dao = db.productDao()
        assertEquals(listOf("Personal"), dao.getPersonalProducts("alice").map { it.productName })
        assertEquals(setOf("Shared Alice", "Shared Bob"), dao.getHouseholdProducts("home").map { it.productName }.toSet())
        val bobsProduct = dao.getHouseholdProducts("home").first { it.userId == "bob" }
        assertEquals(bobsProduct, dao.getHouseholdProductById(bobsProduct.id, "home"))
        assertEquals(null, dao.getHouseholdProductById(bobsProduct.id, "other"))
    }

    @Test fun reminderReadsBothInventoriesRegardlessOfSelectedScreen() = runBlocking {
        seed()
        assertEquals(setOf("Personal", "Shared Alice", "Shared Bob"),
            db.productDao().getAccessibleProducts("alice", "home").map { it.productName }.toSet())
        assertEquals(listOf("Personal"), db.productDao().getAccessibleProducts("alice", null).map { it.productName })
    }

    @Test fun duplicateChecksNeverMergePersonalAndSharedShopping() = runBlocking {
        val dao = db.shoppingItemDao()
        dao.insertItem(ShoppingItem(itemName = "Milk", userId = "alice"))
        dao.insertItem(ShoppingItem(itemName = "Milk", userId = "bob", householdId = "home"))
        dao.insertItem(ShoppingItem(itemName = "Milk", userId = "alice", householdId = "other"))
        assertEquals(listOf("alice"), dao.findActiveUnpurchasedPersonalItemsByName("alice", "milk").map { it.userId })
        assertEquals(listOf("bob"), dao.findActiveUnpurchasedHouseholdItemsByName("home", "milk").map { it.userId })
    }

    @Test fun losingMembershipClearsOnlyThatHouseholdsCache() = runBlocking {
        seed()
        db.shoppingItemDao().insertItem(ShoppingItem(itemName = "Personal", userId = "alice"))
        db.shoppingItemDao().insertItem(ShoppingItem(itemName = "Shared", userId = "bob", householdId = "home"))
        db.productDao().clearHouseholdCache("home")
        db.shoppingItemDao().clearHouseholdCache("home")
        assertEquals(emptyList<Product>(), db.productDao().getAllHouseholdProductsIncludingDeleted("home"))
        assertEquals(listOf("Other home"), db.productDao().getHouseholdProducts("other").map { it.productName })
        assertEquals(listOf("Personal"), db.productDao().getPersonalProducts("alice").map { it.productName })
        assertEquals(listOf("Personal"), db.shoppingItemDao().getPersonalItems("alice").map { it.itemName })
        assertEquals(emptyList<ShoppingItem>(), db.shoppingItemDao().getHouseholdItems("home"))
    }
}
