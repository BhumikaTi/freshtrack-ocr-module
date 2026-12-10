package com.freshtrack.ocr.auth

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.freshtrack.ocr.data.ProductDatabase
import com.freshtrack.ocr.sync.RemoteHousehold
import com.freshtrack.ocr.sync.RemoteHouseholdMember
import com.freshtrack.ocr.sync.toLocal
import io.github.jan.supabase.postgrest.from
import io.github.jan.supabase.auth.auth
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

data class ActiveHousehold(
    val id: String,
    val name: String,
    val inviteCode: String,
    val role: String
) {
    val isOwner: Boolean get() = role == "owner"
}

object HouseholdSession {

    private const val TAG = "FreshTrackHousehold"
    private const val PREFS = "freshtrack_household"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun usable(userId: String) =
        userId.isNotBlank() && userId != CurrentUserProvider.GUEST_USER_ID

    fun cached(context: Context, userId: String): ActiveHousehold? {
        if (!usable(userId)) return null
        val p = prefs(context)
        val id = p.getString("id_$userId", null) ?: return null
        return ActiveHousehold(
            id = id,
            name = p.getString("name_$userId", "") ?: "",
            inviteCode = p.getString("code_$userId", "") ?: "",
            role = p.getString("role_$userId", "member") ?: "member"
        )
    }

    fun activeHouseholdId(context: Context, userId: String? = CurrentUserProvider.getUserId()): String? =
        if (userId == null) null else cached(context, userId)?.id

    private fun save(context: Context, userId: String, household: ActiveHousehold?) {
        val editor = prefs(context).edit()
        if (household == null) {
            editor.remove("id_$userId").remove("name_$userId").remove("code_$userId").remove("role_$userId")
        } else {
            editor.putString("id_$userId", household.id)
                .putString("name_$userId", household.name)
                .putString("code_$userId", household.inviteCode)
                .putString("role_$userId", household.role)
        }
        editor.apply()
    }

    fun clear(context: Context) {
        prefs(context).edit().clear().apply()
    }

    suspend fun refresh(context: Context, userId: String): Result<ActiveHousehold?> =
        withContext(Dispatchers.IO) {
            if (!usable(userId)) return@withContext Result.success(null)
            try {
                val supabase = SupabaseClientProvider.client
                supabase.auth.awaitInitialization()
                check(supabase.auth.currentUserOrNull()?.id == userId) { "Please log in again." }
                val database = ProductDatabase.getDatabase(context)
                val dao = database.householdDao()

                val mine = supabase.from("household_members")
                    .select { filter { eq("user_id", userId) } }
                    .decodeList<RemoteHouseholdMember>()
                    .firstOrNull()

                check(supabase.auth.currentUserOrNull()?.id == userId) { "Your account changed." }
                if (mine == null) {
                    val previous = cached(context, userId)?.id
                    database.withTransaction {
                        dao.getMembershipForUser(userId)?.let { dao.removeMember(it.householdId, userId) }
                        if (previous != null) {
                            database.productDao().clearHouseholdCache(previous)
                            database.shoppingItemDao().clearHouseholdCache(previous)
                        }
                    }
                    save(context, userId, null)
                    return@withContext Result.success(null)
                }

                val household = supabase.from("households")
                    .select { filter { eq("id", mine.householdId) } }
                    .decodeList<RemoteHousehold>()
                    .firstOrNull()
                    ?: return@withContext Result.failure(IllegalStateException("Household not visible"))

                val members = supabase.from("household_members")
                    .select { filter { eq("household_id", mine.householdId) } }
                    .decodeList<RemoteHouseholdMember>()

                check(supabase.auth.currentUserOrNull()?.id == userId) { "Your account changed." }
                database.withTransaction {
                    val previous = cached(context, userId)?.id
                    if (previous != null && previous != household.id) {
                        dao.removeMember(previous, userId)
                        database.productDao().clearHouseholdCache(previous)
                        database.shoppingItemDao().clearHouseholdCache(previous)
                    }
                    dao.upsertHousehold(household.toLocal())
                    dao.clearMembersForHousehold(household.id)
                    dao.upsertMembers(members.map { it.toLocal() })
                }

                val active = ActiveHousehold(
                    id = household.id,
                    name = household.name,
                    inviteCode = household.inviteCode,
                    role = mine.role
                )
                save(context, userId, active)
                Result.success(active)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Household refresh failed: ${e.message}")
                Result.failure(e)
            }
        }
}
