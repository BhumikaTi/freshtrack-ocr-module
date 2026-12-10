package com.freshtrack.ocr

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class InventoryScopeTest {
    @Test fun personalInventoryDoesNotIncludeSharedOrAnotherAccountsRows() {
        val scope = InventoryScope("alice")
        assertTrue(scope.contains("alice", null))
        assertFalse(scope.contains("bob", null))
        assertFalse(scope.contains("alice", "home"))
        assertFalse(scope.contains("bob", "home"))
    }

    @Test fun householdInventoryIncludesOtherMembersButNeverOtherHouseholds() {
        val scope = InventoryScope("alice", "home")
        assertTrue(scope.contains("alice", "home"))
        assertTrue(scope.contains("bob", "home"))
        assertFalse(scope.contains("alice", null))
        assertFalse(scope.contains("alice", "another-home"))
    }
}
