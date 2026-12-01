package com.freshtrack.ocr

object LocationGuesser {
    const val FRIDGE = "Fridge"
    const val FREEZER = "Freezer"

    private val FREEZER_WORDS = listOf(
        "frozen", "ice cream", "icecream", "kulfi", "gelato", "popsicle"
    )

    private val NOT_COLD_DAIRY = listOf(
        "powder", "ghee", "condensed", "evaporated", "uht", "tetra", "long life", "custard"
    )

    private val FRIDGE_WORDS = listOf(

        "milk", "curd", "yogurt", "yoghurt", "dahi", "lassi", "buttermilk", "chaas", "cheese",
        "paneer", "butter", "egg", "tofu",

        "sauce", "ketchup", "mayonnaise", "mayo", "dip", "chutney", "hummus", "dressing", "pesto",

        "cola", "coke", "pepsi", "sprite", "fanta", "soda", "juice", "cold drink", "soft drink",
        "cold coffee", "energy drink", "smoothie", "iced tea", "tonic", "frooti", "maaza",

        "spinach", "palak", "lettuce", "coriander", "dhania", "mint", "pudina", "cucumber",
        "carrot", "capsicum", "broccoli", "cabbage", "cauliflower", "mushroom", "strawberry",
        "strawberries", "blueberry", "blueberries", "grapes", "curry leaves", "spring onion"
    )

    fun guess(name: String?, category: String?): String? {
        val text = " " + (name ?: "").lowercase()
            .replace(Regex("[^a-z0-9 ]"), " ")
            .replace(Regex("\\s+"), " ").trim() + " "
        val cat = (category ?: "").trim().lowercase()

        if (cat in setOf(
                "personal care", "cleaning supplies", "pet supplies", "cosmetics", "medicines"
            )
        ) return null

        if (FREEZER_WORDS.any { has(text, it) }) return FREEZER

        if (cat == "dairy") {
            return if (NOT_COLD_DAIRY.any { has(text, it) }) null else FRIDGE
        }
        if (cat == "meat & seafood") {
            return if (listOf("canned", "tinned", "dried").any { has(text, it) }) null else FRIDGE
        }

        if (cat == "snacks" || cat == "bakery") return null

        if (FRIDGE_WORDS.any { has(text, it) }) {
            if (NOT_COLD_DAIRY.any { has(text, it) } ||
                listOf("peanut butter", "coconut milk", "coconut", "canned", "tinned", "tin").any { has(text, it) }
            ) return null
            return FRIDGE
        }
        return null
    }

    private fun has(text: String, word: String): Boolean =
        text.contains(" $word ") || text.contains(" ${word}s ") || text.contains(" ${word}es ")
}