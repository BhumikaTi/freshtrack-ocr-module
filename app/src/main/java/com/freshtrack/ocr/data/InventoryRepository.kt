package com.freshtrack.ocr.data

import android.content.Context
import com.freshtrack.ocr.InventoryScope
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.auth.HouseholdSession
import com.freshtrack.ocr.auth.InventorySession

/** All screen reads and writes use the same captured account and inventory scope. */
class InventoryRepository(
    context: Context,
    val scope: InventoryScope = InventorySession.current(context)
) {
    private val app = context.applicationContext
    private val db = ProductDatabase.getDatabase(app)
    private val products = db.productDao()
    private val shopping = db.shoppingItemDao()

    fun requireAccess() {
        check(CurrentUserProvider.getUserId() == scope.userId) { "Your account changed. Reopen this screen." }
        check(scope.householdId == null || HouseholdSession.cached(app, scope.userId)?.id == scope.householdId) {
            "You are no longer a member of this household."
        }
    }

    suspend fun products(): List<Product> {
        requireAccess()
        return scope.householdId?.let { products.getHouseholdProducts(it) }
            ?: products.getPersonalProducts(scope.userId)
    }

    suspend fun product(id: Int): Product? {
        requireAccess()
        return scope.householdId?.let { products.getHouseholdProductById(id, it) }
            ?: products.getProductById(id, scope.userId)?.takeIf { scope.contains(it.userId, it.householdId) }
    }

    suspend fun productMatches(name: String): List<Product> {
        requireAccess()
        return scope.householdId?.let { products.findActiveHouseholdProductsByName(it, name) }
            ?: products.findActivePersonalProductsByName(scope.userId, name)
    }

    suspend fun deleteProduct(id: Int) {
        val row = product(id) ?: error("Product no longer exists in this inventory.")
        products.updateProduct(row.copy(deletedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
    }

    suspend fun items(): List<ShoppingItem> {
        requireAccess()
        return scope.householdId?.let { shopping.getHouseholdItems(it) }
            ?: shopping.getPersonalItems(scope.userId)
    }

    suspend fun item(id: Int): ShoppingItem? {
        requireAccess()
        return scope.householdId?.let { shopping.getHouseholdItemById(id, it) }
            ?: shopping.getItemById(id, scope.userId)?.takeIf { scope.contains(it.userId, it.householdId) }
    }

    suspend fun itemMatches(name: String): List<ShoppingItem> {
        requireAccess()
        return scope.householdId?.let { shopping.findActiveUnpurchasedHouseholdItemsByName(it, name) }
            ?: shopping.findActiveUnpurchasedPersonalItemsByName(scope.userId, name)
    }

    suspend fun deleteItem(id: Int) {
        val row = item(id) ?: error("Shopping item no longer exists in this inventory.")
        shopping.updateItem(row.copy(deletedAt = System.currentTimeMillis(), updatedAt = System.currentTimeMillis()))
    }
}
