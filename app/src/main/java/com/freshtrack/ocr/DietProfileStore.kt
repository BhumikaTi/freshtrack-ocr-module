package com.freshtrack.ocr

import android.content.Context
import com.freshtrack.ocr.auth.CurrentUserProvider

object DietProfileStore {

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(
            "freshtrack_diet_" + (CurrentUserProvider.getUserId() ?: "guest"),
            Context.MODE_PRIVATE
        )

    fun load(context: Context): DietProfile {
        val p = prefs(context)
        return DietProfile(
            allergens = p.getStringSet("allergens", emptySet()).orEmpty().toSet(),
            diet = p.getString("diet", DietOptions.DIET_NONE) ?: DietOptions.DIET_NONE,
            conditions = p.getStringSet("conditions", emptySet()).orEmpty().toSet(),
            customAllergens = p.getStringSet("custom_allergens", emptySet()).orEmpty().toSet()
        )
    }

    fun save(context: Context, profile: DietProfile) {
        prefs(context).edit()
            .putStringSet("allergens", profile.allergens)
            .putString("diet", profile.diet)
            .putStringSet("conditions", profile.conditions)
            .putStringSet("custom_allergens", profile.customAllergens)
            .apply()
    }
}