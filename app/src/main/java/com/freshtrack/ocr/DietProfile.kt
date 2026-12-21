package com.freshtrack.ocr

data class DietProfile(
    val allergens: Set<String> = emptySet(),
    val diet: String = DietOptions.DIET_NONE,
    val conditions: Set<String> = emptySet(),
    val customAllergens: Set<String> = emptySet()
) {
    val isEmpty: Boolean
        get() = allergens.isEmpty() && diet == DietOptions.DIET_NONE && conditions.isEmpty() &&
                customAllergens.isEmpty()
}

object DietOptions {
    const val DIET_NONE = "none"
    const val DIET_VEGETARIAN = "vegetarian"
    const val DIET_VEGAN = "vegan"

    const val DIABETES = "diabetes"
    const val BLOOD_PRESSURE = "blood-pressure"
    const val CHOLESTEROL = "cholesterol"
    const val LACTOSE = "lactose"
    const val CELIAC = "celiac"

    data class Option(val key: String, val label: String)

    val ALLERGENS = listOf(
        Option("peanuts", "Peanuts"),
        Option("tree-nuts", "Tree nuts"),
        Option("milk", "Milk"),
        Option("eggs", "Eggs"),
        Option("gluten", "Gluten"),
        Option("soy", "Soy"),
        Option("fish", "Fish"),
        Option("shellfish", "Shellfish"),
        Option("sesame", "Sesame"),
        Option("mustard", "Mustard")
    )

    val DIETS = listOf(
        Option(DIET_NONE, "No restriction"),
        Option(DIET_VEGETARIAN, "Vegetarian"),
        Option(DIET_VEGAN, "Vegan")
    )

    val CONDITIONS = listOf(
        Option(DIABETES, "Diabetes"),
        Option(BLOOD_PRESSURE, "High blood pressure"),
        Option(CHOLESTEROL, "High cholesterol"),
        Option(LACTOSE, "Lactose intolerance"),
        Option(CELIAC, "Celiac disease")
    )

    fun label(list: List<Option>, key: String): String = list.firstOrNull { it.key == key }?.label ?: key

    const val MAX_CUSTOM = 10

    sealed class CustomResult {
        data class Ok(val word: String) : CustomResult()
        data class Error(val message: String) : CustomResult()
    }

    fun addCustom(text: String, existing: Set<String>): CustomResult {
        val word = text.trim().replace(Regex("\\s+"), " ").lowercase()
        if (word.length < 3) return CustomResult.Error("Type at least 3 letters.")
        if (word.length > 30 || !Regex("^[\\p{L}][\\p{L} '\\-]*$").matches(word)) {
            return CustomResult.Error("Use letters only, for example kiwi.")
        }
        if (word in existing) return CustomResult.Error("That one is already added.")
        if (ALLERGENS.any { it.label.lowercase() == word || it.key == word }) {
            return CustomResult.Error("That one is already in the list above.")
        }
        if (existing.size >= MAX_CUSTOM) return CustomResult.Error("You can add up to $MAX_CUSTOM.")
        return CustomResult.Ok(word)
    }
}

data class ProductFacts(
    val allergenTags: List<String> = emptyList(),
    val ingredients: String? = null,
    val analysisTags: List<String> = emptyList(),
    val sugarsPer100g: Double? = null,
    val saltPer100g: Double? = null,
    val saturatedFatPer100g: Double? = null
)

data class DietWarning(val level: Level, val text: String) {
    enum class Level { DANGER, CAUTION, INFO }
}

object DietChecker {

    private data class AllergenRule(val tags: Set<String>, val words: List<String>)

    private val RULES = mapOf(
        "peanuts" to AllergenRule(setOf("peanuts", "peanut"), listOf("peanut", "groundnut", "arachis")),
        "tree-nuts" to AllergenRule(
            setOf("nuts", "tree-nuts"),
            listOf("almond", "cashew", "walnut", "hazelnut", "pistachio", "pecan", "macadamia", "brazil nut")
        ),
        "milk" to AllergenRule(
            setOf("milk"),
            listOf("milk", "whey", "casein", "butter", "cheese", "cream", "lactose", "ghee", "curd", "yoghurt", "yogurt", "paneer")
        ),
        "eggs" to AllergenRule(setOf("eggs", "egg"), listOf("egg", "albumin", "mayonnaise")),
        "gluten" to AllergenRule(
            setOf("gluten"),
            listOf("wheat", "barley", "rye", "gluten", "malt", "semolina", "spelt", "maida", "atta")
        ),
        "soy" to AllergenRule(setOf("soybeans", "soy"), listOf("soy", "soya", "tofu", "edamame")),
        "fish" to AllergenRule(setOf("fish"), listOf("fish", "salmon", "tuna", "cod", "anchov", "sardine")),
        "shellfish" to AllergenRule(
            setOf("crustaceans", "molluscs", "shellfish"),
            listOf("shrimp", "prawn", "crab", "lobster", "mussel", "oyster", "squid", "clam")
        ),
        "sesame" to AllergenRule(setOf("sesame-seeds", "sesame"), listOf("sesame", "tahini")),
        "mustard" to AllergenRule(setOf("mustard"), listOf("mustard"))
    )

    private val VEGAN_WORDS = listOf(
        "milk", "whey", "casein", "butter", "cheese", "cream", "egg", "honey", "gelatin", "lard",
        "beef", "pork", "chicken", "meat", "fish", "anchov", "shrimp", "ghee", "lactose"
    )
    private val VEGETARIAN_WORDS = listOf(
        "gelatin", "lard", "beef", "pork", "chicken", "meat", "fish", "anchov", "shrimp", "mutton", "bacon", "ham"
    )

    private fun mentions(text: String?, words: List<String>): String? {
        if (text.isNullOrBlank()) return null
        val t = text.lowercase()
        return words.firstOrNull { Regex("""\b${Regex.escape(it)}\w*""").containsMatchIn(t) }
    }

    private fun fmt(v: Double): String =
        if (v % 1.0 == 0.0) v.toInt().toString() else String.format(java.util.Locale.ENGLISH, "%.1f", v)

    fun check(profile: DietProfile, facts: ProductFacts): List<DietWarning> {
        if (profile.isEmpty) return emptyList()
        val out = mutableListOf<DietWarning>()

        val avoided = LinkedHashMap<String, String>()
        profile.allergens.forEach { avoided[it] = "you avoid ${DietOptions.label(DietOptions.ALLERGENS, it).lowercase()}" }
        if (DietOptions.LACTOSE in profile.conditions && "milk" !in avoided) avoided["milk"] = "lactose intolerance"
        if (DietOptions.CELIAC in profile.conditions && "gluten" !in avoided) avoided["gluten"] = "celiac disease"

        val tags = facts.allergenTags.map { it.removePrefix("en:").lowercase() }.toSet()
        val noAllergenData = tags.isEmpty() && facts.ingredients.isNullOrBlank()

        if (avoided.isNotEmpty() || profile.customAllergens.isNotEmpty()) {
            var anyHit = false
            for ((key, reason) in avoided) {
                val rule = RULES[key] ?: continue
                val name = DietOptions.label(DietOptions.ALLERGENS, key)
                if (tags.any { it in rule.tags }) {
                    out += DietWarning(DietWarning.Level.DANGER, "Contains ${name.lowercase()} ($reason).")
                    anyHit = true
                } else {
                    val word = mentions(facts.ingredients, rule.words)
                    if (word != null) {
                        out += DietWarning(
                            DietWarning.Level.CAUTION,
                            "Ingredients mention \"$word\", which may mean ${name.lowercase()} ($reason)."
                        )
                        anyHit = true
                    }
                }
            }
            for (word in profile.customAllergens) {
                val reason = "you avoid $word"
                val tagged = tags.any { it == word || it == word.replace(' ', '-') }
                if (tagged) {
                    out += DietWarning(DietWarning.Level.DANGER, "Contains $word ($reason).")
                    anyHit = true
                } else {
                    val variants = listOf(word, word.removeSuffix("es"), word.removeSuffix("s"))
                        .filter { it.length >= 3 }.distinct()
                    val hit = mentions(facts.ingredients, variants)
                    if (hit != null) {
                        out += DietWarning(
                            DietWarning.Level.CAUTION,
                            "Ingredients mention \"$hit\", which may mean $word ($reason)."
                        )
                        anyHit = true
                    }
                }
            }
            if (noAllergenData) {
                out += DietWarning(
                    DietWarning.Level.INFO,
                    "No allergen or ingredient data, so I can't check your allergies. Please read the packaging."
                )
            } else if (!anyHit) {
                out += DietWarning(
                    DietWarning.Level.INFO,
                    "No match for your allergies in the available data. Data can be incomplete, so still check the packaging."
                )
            }
        }

        val analysis = facts.analysisTags.map { it.removePrefix("en:").lowercase() }.toSet()
        when (profile.diet) {
            DietOptions.DIET_VEGAN -> {
                when {
                    "non-vegan" in analysis ->
                        out += DietWarning(DietWarning.Level.DANGER, "Not vegan.")
                    "maybe-vegan" in analysis || "vegan-status-unknown" in analysis ->
                        out += DietWarning(DietWarning.Level.CAUTION, "May not be vegan. Check the ingredients.")
                    "vegan" in analysis -> Unit
                    else -> {
                        val word = mentions(facts.ingredients, VEGAN_WORDS)
                        out += if (word != null)
                            DietWarning(DietWarning.Level.CAUTION, "Ingredients mention \"$word\", so it may not be vegan.")
                        else
                            DietWarning(DietWarning.Level.INFO, "Can't tell if this is vegan. Please check the packaging.")
                    }
                }
            }

            DietOptions.DIET_VEGETARIAN -> {
                when {
                    "non-vegetarian" in analysis ->
                        out += DietWarning(DietWarning.Level.DANGER, "Not vegetarian.")
                    "maybe-vegetarian" in analysis || "vegetarian-status-unknown" in analysis ->
                        out += DietWarning(DietWarning.Level.CAUTION, "May not be vegetarian. Check the ingredients.")
                    "vegetarian" in analysis || "vegan" in analysis -> Unit
                    else -> {
                        val word = mentions(facts.ingredients, VEGETARIAN_WORDS)
                        out += if (word != null)
                            DietWarning(DietWarning.Level.CAUTION, "Ingredients mention \"$word\", so it may not be vegetarian.")
                        else
                            DietWarning(DietWarning.Level.INFO, "Can't tell if this is vegetarian. Please check the packaging.")
                    }
                }
            }
        }

        val needsNutrition = listOf(DietOptions.DIABETES, DietOptions.BLOOD_PRESSURE, DietOptions.CHOLESTEROL)
            .any { it in profile.conditions }
        if (needsNutrition) {
            val noNutrition = facts.sugarsPer100g == null && facts.saltPer100g == null && facts.saturatedFatPer100g == null
            if (noNutrition) {
                out += DietWarning(DietWarning.Level.INFO, "No nutrition data, so I can't check it against your health conditions.")
            } else {
                if (DietOptions.DIABETES in profile.conditions) facts.sugarsPer100g?.let {
                    if (it > 22.5) out += DietWarning(DietWarning.Level.CAUTION, "High in sugar: ${fmt(it)} g per 100 g (diabetes).")
                    else if (it > 5.0) out += DietWarning(DietWarning.Level.INFO, "Moderate sugar: ${fmt(it)} g per 100 g (diabetes).")
                }
                if (DietOptions.BLOOD_PRESSURE in profile.conditions) facts.saltPer100g?.let {
                    if (it > 1.5) out += DietWarning(DietWarning.Level.CAUTION, "High in salt: ${fmt(it)} g per 100 g (blood pressure).")
                    else if (it > 0.3) out += DietWarning(DietWarning.Level.INFO, "Moderate salt: ${fmt(it)} g per 100 g (blood pressure).")
                }
                if (DietOptions.CHOLESTEROL in profile.conditions) facts.saturatedFatPer100g?.let {
                    if (it > 5.0) out += DietWarning(DietWarning.Level.CAUTION, "High in saturated fat: ${fmt(it)} g per 100 g (cholesterol).")
                }
            }
        }

        return out.sortedBy { it.level.ordinal }
    }
}