package com.freshtrack.ocr.data

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface HouseholdDao {

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertHousehold(household: Household)

    @Query("SELECT * FROM households WHERE id = :householdId LIMIT 1")
    suspend fun getHouseholdById(householdId: String): Household?

    @Query("SELECT * FROM households ORDER BY createdAt DESC")
    suspend fun getAllHouseholds(): List<Household>

    @Query("DELETE FROM households WHERE id = :householdId")
    suspend fun deleteHouseholdById(householdId: String)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMember(member: HouseholdMember)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMembers(members: List<HouseholdMember>)

    @Query("SELECT * FROM household_members WHERE householdId = :householdId ORDER BY joinedAt ASC")
    suspend fun getMembersForHousehold(householdId: String): List<HouseholdMember>

    @Query("SELECT * FROM household_members WHERE userId = :userId LIMIT 1")
    suspend fun getMembershipForUser(userId: String): HouseholdMember?

    @Query("DELETE FROM household_members WHERE householdId = :householdId AND userId = :userId")
    suspend fun removeMember(householdId: String, userId: String)

    @Query("DELETE FROM household_members WHERE householdId = :householdId")
    suspend fun clearMembersForHousehold(householdId: String)
}