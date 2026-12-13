package com.freshtrack.ocr.data

import android.content.Context
import com.freshtrack.ocr.auth.CurrentUserProvider
import com.freshtrack.ocr.auth.HouseholdSession
import com.freshtrack.ocr.auth.InventorySession
import com.freshtrack.ocr.auth.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import io.github.jan.supabase.postgrest.postgrest
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

@Serializable
data class HouseholdPerson(
    @SerialName("user_id") val userId: String,
    @SerialName("display_name") val name: String,
    val role: String,
    @SerialName("joined_at") val joinedAt: String
)

class HouseholdRepository(context: Context) {
    private val app = context.applicationContext
    private val client get() = SupabaseClientProvider.client
    private val memberCache = app.getSharedPreferences("freshtrack_household_people", Context.MODE_PRIVATE)
    private val json = Json { ignoreUnknownKeys = true }

    fun cachedMembers(userId: String, householdId: String): List<HouseholdPerson> = runCatching {
        memberCache.getString("members_${userId}_$householdId", null)
            ?.let { json.decodeFromString<List<HouseholdPerson>>(it) }.orEmpty()
    }.getOrDefault(emptyList())

    private suspend fun account(): String {
        client.auth.awaitInitialization()
        return client.auth.currentUserOrNull()?.id ?: error("Log in to create or join a household.")
    }

    suspend fun refresh() = HouseholdSession.refresh(app, account()).getOrThrow()

    suspend fun create(name: String) {
        val userId = account()
        require(name.trim().length in 1..60) { "Use a name between 1 and 60 characters." }
        client.postgrest.rpc("ft_create_household", buildJsonObject { put("p_name", name.trim()) })
        selectAfterJoining(userId)
    }

    suspend fun join(code: String) {
        val userId = account()
        require(code.trim().isNotEmpty()) { "Enter an invite code." }
        client.postgrest.rpc("ft_join_household", buildJsonObject { put("p_invite_code", code.trim()) })
        selectAfterJoining(userId)
    }

    private suspend fun selectAfterJoining(userId: String) {
        check(CurrentUserProvider.getUserId() == userId) { "Your account changed." }
        val household = HouseholdSession.refresh(app, userId).getOrThrow()
            ?: error("Refresh your household to finish loading it.")
        InventorySession.select(app, household.id)
    }

    suspend fun members(): List<HouseholdPerson> {
        val userId = account()
        val householdId = requireNotNull(HouseholdSession.activeHouseholdId(app, userId))
        val people = client.postgrest.rpc("ft_household_members").decodeList<HouseholdPerson>()
        check(CurrentUserProvider.getUserId() == userId &&
            HouseholdSession.activeHouseholdId(app, userId) == householdId) { "Your account changed." }
        memberCache.edit().putString("members_${userId}_$householdId", json.encodeToString(people)).apply()
        return people
    }

    suspend fun manage(action: String, name: String? = null, memberId: String? = null) {
        val userId = account()
        client.postgrest.rpc("ft_manage_household", buildJsonObject {
            put("p_action", action)
            name?.let { put("p_name", it.trim()) }
            memberId?.let { put("p_member_id", it) }
        })
        check(CurrentUserProvider.getUserId() == userId) { "Your account changed." }
        HouseholdSession.refresh(app, userId).getOrThrow()
        if (action == "leave" || action == "delete") InventorySession.select(app, null)
    }
}
