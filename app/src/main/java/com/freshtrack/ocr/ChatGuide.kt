package com.freshtrack.ocr

import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductCategories
import java.time.LocalDate
import java.time.format.DateTimeFormatter

data class GuideChoice(val label: String, val value: String)

data class GuideState(
    val mode: String = "",
    val productId: String = "",
    val field: String = "",
    val main: String = ""
)

data class GuideStep(
    val text: String,
    val choices: List<GuideChoice> = emptyList(),
    val state: GuideState? = null,
    val typed: Boolean = false,
    val ask: LocalAsk? = null,
    val query: String? = null,
    val answer: LocalAnswer? = null
)

object ChatGuide {
    private const val MAX_PRODUCTS = 8

    val LOCATIONS = listOf("Fridge", "Freezer", "Pantry", "Kitchen cupboard", "Bathroom")

    private val VIEW = listOf(
        "Expiring soon" to "what's expiring soon",
        "Expires today" to "what expires today",
        "Already expired" to "what has expired",
        "My shopping list" to "show my shopping list",
        "All my products" to "show my products",
        "What's in my fridge" to "what is in my fridge",
        "Waste this month" to "how much did i waste"
    )

    private val STORED = DateTimeFormatter.ofPattern("dd/MM/yyyy")

    fun root() = GuideStep(
        "What would you like to do?",
        listOf(
            GuideChoice("Add an item", "add"),
            GuideChoice("Change an item", "change"),
            GuideChoice("Mark as used", "used"),
            GuideChoice("View my items", "view"),
            GuideChoice("Search", "search")
        )
    )

    fun choose(state: GuideState?, value: String, ctx: LocalContext): GuideStep = when {
        value == "root" -> root()
        value == "add" -> GuideStep(
            "Where should it go?",
            listOf(GuideChoice("Shopping list", "add:shop"), GuideChoice("Product list (with expiry date)", "add:prod"))
        )
        value == "add:shop" -> GuideStep(
            "What should I add to your shopping list? For example: 2 eggs",
            ask = LocalAsk.ItemName(LocalAsk.Kind.SHOPPING)
        )
        value == "add:prod" -> GuideStep(
            "Which product do you want to add? For example: Milk",
            ask = LocalAsk.ItemName(LocalAsk.Kind.PRODUCT)
        )
        value == "view" -> GuideStep("What do you want to see?", VIEW.map { GuideChoice(it.first, "q:" + it.second) })
        value.startsWith("q:") -> GuideStep("", query = value.removePrefix("q:"))
        value == "search" -> GuideStep(
            "What are you looking for? Type a product name.",
            state = GuideState("search"), typed = true
        )
        value == "used" -> pickProduct("used", ctx.products)
        value == "change" -> pickProduct("change", ctx.products)
        value == "more" -> GuideStep(
            "Type part of the product's name.",
            state = GuideState(state?.mode.orEmpty(), field = "pickname"), typed = true
        )
        value.startsWith("p:") -> picked(state?.mode.orEmpty(), value.removePrefix("p:"), ctx)
        value.startsWith("f:") -> field(state, value.removePrefix("f:"), ctx)
        value.startsWith("loc:") -> location(state, value.removePrefix("loc:"), ctx)
        value.startsWith("cm:") -> {
            val main = value.removePrefix("cm:")
            GuideStep(
                "Which type of $main?",
                ProductCategories.subs(main).map { GuideChoice(it, "cs:$it") },
                state = state?.copy(main = main)
            )
        }
        value.startsWith("cs:") -> {
            val product = find(ctx, state?.productId.orEmpty())
            if (product == null || state == null) missing()
            else update(
                product, "category", ProductCategories.pathOf(state.main, value.removePrefix("cs:")),
                ProductCategories.label(product.category), ProductCategories.label(ProductCategories.pathOf(state.main, value.removePrefix("cs:")))
            )
        }
        else -> root()
    }

    fun typed(state: GuideState?, text: String, ctx: LocalContext): GuideStep? {
        val t = text.trim()
        if (state == null || t.isEmpty()) return null
        if (state.mode == "search") return GuideStep("", query = "do i have $t")

        if (state.field == "pickname") {
            val matches = ctx.products.filter { it.productName.contains(t, ignoreCase = true) }
            return if (matches.isEmpty()) GuideStep(
                "I couldn't find \"$t\". Try another name.", state = state, typed = true
            ) else pickProduct(state.mode, matches)
        }

        val product = find(ctx, state.productId) ?: return missing()
        return when (state.field) {
            "qty" -> {
                val parsed = parseQuantity(t, product.quantityUnit)
                if (parsed == null) retry(state, "I couldn't read that. Try 3, 2 kg or 1.5 litres.")
                else update(
                    product, "quantity", "", QuantityUnits.format(product.quantity, product.quantityUnit),
                    QuantityUnits.format(parsed.first, parsed.second), parsed.first, parsed.second
                )
            }
            "exp" -> {
                val date = ChatDates.parse(t, ctx.today)
                when {
                    date == null -> retry(state, "I couldn't read that date. Try 27 Dec 2026 or \"in 5 days\".")
                    date.isBefore(ctx.today.minusYears(1)) || date.isAfter(ctx.today.plusYears(15)) ->
                        retry(state, "That date is too far away to be right. Try another one.")
                    else -> update(product, "expiry", ChatDates.format(date), product.expiryDate, ChatDates.format(date))
                }
            }
            "loc" ->
                if (t.length > 30) retry(state, "That is too long for a location. Try a shorter one.")
                else update(product, "location", t, product.location.ifBlank { "not set" }, t)
            "name" ->
                if (t.length > 40) retry(state, "That is too long for a name. Try a shorter one.")
                else update(product, "name", t, product.productName, t)
            else -> null
        }
    }

    fun parseQuantity(text: String, currentUnit: String): Pair<Double, String>? {
        val m = Regex("""^(\d+(?:[.,]\d+)?)\s*([a-z]*)\.?$""").find(text.trim().lowercase()) ?: return null
        val number = QuantityUnits.parse(m.groupValues[1]) ?: return null
        val unit = when (m.groupValues[2]) {
            "" -> currentUnit
            "kg", "kgs", "kilo", "kilos", "kilogram", "kilograms" -> "kg"
            "g", "gm", "gms", "gram", "grams" -> "g"
            "l", "lt", "ltr", "litre", "litres", "liter", "liters" -> "l"
            "ml", "mls" -> "ml"
            "pcs", "pc", "piece", "pieces" -> "pcs"
            "pack", "packs", "packet", "packets" -> "pack"
            else -> return null
        }
        return number to unit
    }

    private fun pickProduct(mode: String, products: List<Product>): GuideStep {
        if (products.isEmpty()) return GuideStep("You don't have any saved products yet.")
        val sorted = products.sortedBy { expiry(it) ?: LocalDate.MAX }
        val shown = sorted.take(MAX_PRODUCTS)
        val choices = shown.map { GuideChoice(it.productName.trim().ifEmpty { "Unnamed" }, "p:" + it.syncId) } +
                (if (sorted.size > MAX_PRODUCTS || mode.isNotEmpty()) listOf(GuideChoice("Type a name instead", "more")) else emptyList())
        val text = if (mode == "used") "Which item did you use?" else "Which item do you want to change?"
        return GuideStep(text, choices, state = GuideState(mode))
    }

    private fun picked(mode: String, id: String, ctx: LocalContext): GuideStep {
        val product = find(ctx, id) ?: return missing()
        return if (mode == "used") GuideStep("", answer = LocalAssistant.markUsedAnswer(product))
        else GuideStep(
            "What do you want to change on \"${product.productName.trim()}\"?",
            listOf(
                GuideChoice("Quantity", "f:qty"),
                GuideChoice("Location", "f:loc"),
                GuideChoice("Expiry date", "f:exp"),
                GuideChoice("Category", "f:cat"),
                GuideChoice("Name", "f:name")
            ),
            state = GuideState("change", productId = product.syncId)
        )
    }

    private fun field(state: GuideState?, which: String, ctx: LocalContext): GuideStep {
        val product = find(ctx, state?.productId.orEmpty()) ?: return missing()
        val s = state ?: return missing()
        val name = product.productName.trim()
        return when (which) {
            "qty" -> GuideStep(
                "New quantity for \"$name\"? It is ${QuantityUnits.format(product.quantity, product.quantityUnit)} now. " +
                        "You can add a unit, like 3, 2 kg or 1.5 litres.",
                state = s.copy(field = "qty"), typed = true
            )
            "loc" -> GuideStep(
                "Where is \"$name\" kept?",
                LOCATIONS.map { GuideChoice(it, "loc:$it") } + GuideChoice("Type another place", "loc:?"),
                state = s.copy(field = "loc")
            )
            "exp" -> GuideStep(
                "New expiry date for \"$name\"? It is ${product.expiryDate} now. For example 27 Dec 2026 or \"in 5 days\".",
                state = s.copy(field = "exp"), typed = true
            )
            "cat" -> GuideStep(
                "Which category fits \"$name\"?",
                ProductCategories.mains().map { GuideChoice(it, "cm:$it") },
                state = s.copy(field = "cat")
            )
            "name" -> GuideStep("What is the new name?", state = s.copy(field = "name"), typed = true)
            else -> root()
        }
    }

    private fun location(state: GuideState?, value: String, ctx: LocalContext): GuideStep {
        val product = find(ctx, state?.productId.orEmpty()) ?: return missing()
        val s = state ?: return missing()
        if (value == "?") return GuideStep("Type the place, for example Balcony.", state = s.copy(field = "loc"), typed = true)
        return update(product, "location", value, product.location.ifBlank { "not set" }, value)
    }

    private fun update(
        product: Product,
        field: String,
        value: String,
        old: String,
        new: String,
        number: Double = 0.0,
        unit: String = QuantityUnits.DEFAULT
    ): GuideStep {
        val label = when (field) {
            "expiry" -> "expiry date"
            else -> field
        }
        val action = LocalAction.UpdateProduct(product.syncId, product.productName.trim(), field, value, number, unit)
        return GuideStep(
            "",
            answer = LocalAnswer(
                "Change the $label of \"${product.productName.trim()}\" from $old to $new?",
                action = action,
                precise = true
            )
        )
    }

    private fun retry(state: GuideState, text: String) = GuideStep(text, state = state, typed = true)

    private fun missing() = GuideStep("I couldn't find that product any more.")

    private fun find(ctx: LocalContext, id: String): Product? = ctx.products.firstOrNull { it.syncId == id }

    private fun expiry(p: Product): LocalDate? = try {
        LocalDate.parse(p.expiryDate, STORED)
    } catch (_: Exception) {
        null
    }
}