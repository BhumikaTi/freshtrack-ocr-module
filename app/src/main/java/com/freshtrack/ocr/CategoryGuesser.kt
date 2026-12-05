package com.freshtrack.ocr

import com.freshtrack.ocr.data.ProductCategories

object CategoryGuesser {

    private data class Rule(val main: String, val sub: String, val keywords: List<String>)

    private val RULES: List<Rule> = listOf(
        Rule("Pet Supplies", "Pet Food", listOf("dog food", "cat food", "puppy food", "kitten food", "pet food", "pedigree", "whiskas", "dog", "puppy", "kitten", "cat")),
        Rule("Pet Supplies", "Pet Care", listOf("cat litter", "litter", "pet shampoo", "pet ")),

        Rule("Medicines", "Tablets", listOf("tablet", "paracetamol", "ibuprofen", "antacid", "vitamin", "supplement", "pain relief")),
        Rule("Medicines", "Capsules", listOf("capsule")),
        Rule("Medicines", "Syrups", listOf("syrup", "cough")),
        Rule("Medicines", "First Aid", listOf("bandage", "antiseptic", "ointment", "balm", "plaster", "dettol", "eye drop")),

        Rule("Household", "Laundry", listOf("laundry", "fabric softener", "surf excel", "detergent", "ariel", "tide")),
        Rule("Household", "Cleaning Supplies", listOf("dishwash", "dish wash", "floor cleaner", "toilet cleaner", "bleach", "disinfectant", "vim", "harpic", "lizol", "glass cleaner")),

        Rule("Cosmetics", "Makeup", listOf("lipstick", "foundation", "kajal", "mascara", "eyeliner", "compact", "nail polish")),
        Rule("Cosmetics", "Fragrance", listOf("perfume", "fragrance", "cologne", "attar", "body spray")),
        Rule("Cosmetics", "Haircare", listOf("shampoo", "conditioner", "hair oil", "hair gel", "hair serum", "hair mask")),
        Rule("Cosmetics", "Skincare", listOf("moisturizer", "moisturiser", "moisturizing", "moisturising", "lip balm", "serum", "sunscreen", "face cream", "night cream", "toner", "face mask", "body lotion", "cold cream", "skin")),

        Rule("Personal Care", "Oral Care", listOf("toothpaste", "toothbrush", "mouthwash")),
        Rule("Personal Care", "Shaving", listOf("razor", "shaving")),
        Rule("Personal Care", "Bath & Body", listOf("soap", "face wash", "facewash", "hand wash", "handwash", "body wash", "deodorant", "deo ", "sanitary", "sanitizer", "sanitiser", "talc", "powder", "wipes", "diaper")),

        Rule("Food", "Frozen Food", listOf("frozen", "ice cream", "icecream", "kulfi", "nuggets", "frozen peas", "french fries")),
        Rule("Food", "Pantry", listOf("ketchup", "sauce", "jam", "pickle", "soup", "puree", "tomato paste", "peanut butter")),
        Rule("Food", "Dairy", listOf("milk", "curd", "yogurt", "yoghurt", "cheese", "butter", "paneer", "ghee", "cream", "dahi", "lassi")),
        Rule("Food", "Meat & Seafood", listOf("chicken", "mutton", "fish", "prawn", "shrimp", "meat", "sausage", "salami", "egg", "bacon")),
        Rule("Food", "Bakery", listOf("bread", "bun", "cake", "pastry", "croissant", "muffin", "cookie dough", "pav", "rusk", "bagel")),
        Rule("Food", "Beverages", listOf("juice", "cola", "soda", "tea", "coffee", "energy drink", "mineral water", "drinking water", "squash", "smoothie", "sharbat", "lemonade", "beer", "wine")),
        Rule("Food", "Snacks", listOf("biscuit", "chips", "namkeen", "chocolate", "candy", "wafer", "cracker", "popcorn", "bhujia", "cookies", "snack", "bar", "chikki", "mixture", "kurkure")),
        Rule("Food", "Fruits & Vegetables", listOf("apple", "banana", "mango", "orange", "grapes", "tomato", "potato", "onion", "carrot", "spinach", "fruit", "vegetable", "lettuce", "cucumber", "capsicum")),
        Rule("Food", "Pantry", listOf("rice", "atta", "flour", "maida", "dal", "lentil", "oil", "salt", "sugar", "masala", "spice", "pasta", "noodles", "sauce", "ketchup", "jam", "honey", "oats", "cereal", "pickle", "vinegar", "besan", "poha", "soup", "peanut butter"))
    )

    fun guess(name: String?): String? {
        val text = " " + (name ?: "").lowercase().replace(Regex("[^a-z0-9& ]"), " ").replace(Regex("\\s+"), " ").trim() + " "
        if (text.isBlank()) return null
        for (rule in RULES) {
            if (rule.keywords.any { k -> matches(text, k) }) {
                return ProductCategories.pathOf(rule.main, rule.sub)
            }
        }
        return null
    }

    fun ruleNames(): List<Pair<String, String>> = RULES.map { it.main to it.sub }

    private fun matches(text: String, keyword: String): Boolean {
        val k = keyword.lowercase()
        return text.contains(" ${k.trim()} ") || text.contains(" ${k.trim()}s ")
    }
}