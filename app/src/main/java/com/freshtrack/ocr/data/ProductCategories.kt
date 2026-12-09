package com.freshtrack.ocr.data

/**
 * Two-level categories: main category > subcategory.
 * Saved as "Food > Dairy". Old single-name values like "Dairy" still work.
 */
object ProductCategories {

    private const val SEPARATOR = " > "
    private const val OTHER = "Other"

    val TREE: LinkedHashMap<String, List<String>> = linkedMapOf(
        "Food" to listOf(
            "Dairy", "Bakery", "Snacks", "Beverages", "Frozen Food",
            "Fruits & Vegetables", "Meat & Seafood", "Pantry", "Sauces", "Spices", OTHER
        ),
        "Medicines" to listOf("Tablets", "Syrups", "Capsules", "First Aid", "Vitamins & Supplements", OTHER),
        "Cosmetics" to listOf("Skincare", "Haircare", "Makeup", "Fragrance", OTHER),
        "Personal Care" to listOf("Oral Care", "Bath & Body", "Shaving", "Sanitary", OTHER),
        "Household" to listOf("Cleaning Supplies", "Laundry", OTHER),
        "Pet Supplies" to listOf("Pet Food", "Pet Care", OTHER),
        "Other" to listOf(OTHER)
    )

    fun mains(): List<String> = TREE.keys.toList()

    fun subs(main: String): List<String> = TREE[main] ?: listOf(OTHER)

    fun pathOf(main: String, sub: String): String = "$main$SEPARATOR$sub"

    /** Returns (main, sub) for any stored value, new or old. */
    fun parse(stored: String?): Pair<String, String> {
        val value = stored?.trim().orEmpty()
        if (value.isEmpty()) return "Other" to OTHER

        // New format: "Food > Dairy"
        if (value.contains(SEPARATOR)) {
            val parts = value.split(SEPARATOR, limit = 2)
            val main = TREE.keys.firstOrNull { it.equals(parts[0], ignoreCase = true) }
            if (main != null) {
                val sub = subs(main).firstOrNull { it.equals(parts[1], ignoreCase = true) } ?: OTHER
                return main to sub
            }
        }

        // Old format: a single name such as "Dairy" or "Medicines"
        TREE.keys.firstOrNull { it.equals(value, ignoreCase = true) }?.let {
            return it to OTHER
        }
        TREE.forEach { (main, list) ->
            list.firstOrNull { it.equals(value, ignoreCase = true) }?.let {
                return main to it
            }
        }

        return "Other" to OTHER
    }

    fun main(stored: String?): String = parse(stored).first

    /** Short text for cards, e.g. "Food · Dairy". */
    fun label(stored: String?): String {
        val (main, sub) = parse(stored)
        return when {
            main == sub -> main
            sub == OTHER -> main
            else -> "$main · $sub"
        }
    }
}
