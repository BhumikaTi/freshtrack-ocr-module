package com.freshtrack.ocr

import com.freshtrack.ocr.data.Product
import com.freshtrack.ocr.data.ProductCategories
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

sealed class LocalAction {
    data class AddToShopping(val name: String, val quantity: Int = 1) : LocalAction()
    data class MarkUsed(val productSyncId: String, val productName: String) : LocalAction()

    data class UpdateProduct(
        val productSyncId: String,
        val productName: String,
        val field: String,
        val value: String,
        val number: Double = 0.0,
        val unit: String = "unit"
    ) : LocalAction()

    data class AddProduct(
        val name: String,
        val quantity: Int,
        val expiryDate: String,
        val category: String,
        val location: String
    ) : LocalAction()
}

sealed class LocalAsk {
    data class Destination(val name: String, val quantity: Int, val expiry: LocalDate?) : LocalAsk()

    data class Expiry(val name: String, val quantity: Int) : LocalAsk()

    data class ItemName(val kind: Kind) : LocalAsk()

    enum class Kind { SHOPPING, PRODUCT, USED }
}

data class LocalAnswer(
    val text: String,
    val action: LocalAction? = null,
    val precise: Boolean = false,
    val ask: LocalAsk? = null
)

data class LocalContext(
    val products: List<Product>,
    val today: LocalDate = LocalDate.now(),
    val month: MonthStats? = null,

    val shoppingItems: List<String> = emptyList()
)

object LocalAssistant {
    const val FALLBACK_NOTE = "I can't reach the AI right now, so this comes from your saved list.\n\n"

    private const val MAX_LINES = 5
    private const val MAX_LIST = 8
    private val DATE_FORMAT = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)

    fun reply(question: String, ctx: LocalContext): LocalAnswer? {
        val q = command(normalize(question))
        if (q.isEmpty()) return null

        return greeting(q)
            ?: addSomething(q, ctx)
            ?: markUsed(q, ctx)
            ?: stats(q, ctx)
            ?: shoppingList(q, ctx)
            ?: productList(q, ctx)
            ?: location(q, ctx)
            ?: lookup(q, ctx)
            ?: window(q, ctx)
            ?: category(q, ctx)
            ?: count(q, ctx)
            ?: expired(q, ctx)
            ?: useFirst(q, ctx)
    }

    fun continueAsk(ask: LocalAsk, text: String, ctx: LocalContext): LocalAnswer? {
        val q = command(normalize(text))
        if (q.isEmpty()) return null
        if (isNo(q)) return LocalAnswer("OK, cancelled. Nothing was changed.", precise = true)

        return when (ask) {
            is LocalAsk.Destination -> {
                when {
                    Regex("""\b(?:shop\w*|grocer\w*|buy|cart|list)\b""").containsMatchIn(q) &&
                            !Regex("""\bproducts?\b""").containsMatchIn(q) ->
                        shoppingConfirm(ask.name, ask.quantity)

                    Regex("""\b(?:products?|inventory|stock|track\w*|pantry|items?)\b""").containsMatchIn(q) ->
                        productFlow(ask.name, ask.quantity, ask.expiry, ctx)

                    else -> null
                }
            }

            is LocalAsk.ItemName -> {
                val item = splitItem(q)
                if (item == null) null
                else when (ask.kind) {
                    LocalAsk.Kind.SHOPPING -> shoppingConfirm(item.second, item.first)
                    LocalAsk.Kind.PRODUCT -> productFlow(item.second, item.first, null, ctx)
                    LocalAsk.Kind.USED -> markUsed("used " + item.second.lowercase(), ctx)
                }
            }

            is LocalAsk.Expiry -> {
                val date = ChatDates.parse(
                    q.replace(Regex("^(?:it |that |they )?(?:will )?(?:expires?|expiring|expiry(?: date)?(?: is)?|exp)\\s+"), ""),
                    ctx.today
                )
                if (date != null) productConfirm(ask.name, ask.quantity, date)
                else null
            }
        }
    }

    fun isYes(text: String): Boolean = normalize(text).removeSuffix(" pls") in YES
    fun isNo(text: String): Boolean = normalize(text) in NO

    private val YES = setOf(
        "yes", "y", "yeah", "yep", "yup", "ok", "okay", "sure", "confirm", "do it", "go ahead",
        "yes please", "haan", "han", "ha", "haa", "theek hai", "kar do", "karo", "haan kar do"
    )
    private val NO = setOf(
        "no", "n", "nope", "cancel", "stop", "nahi", "nahin", "nahi karo", "mat karo", "dont",
        "don't", "no thanks", "never mind", "nevermind", "leave it"
    )

    data class MenuEntry(
        val label: String,
        val query: String? = null,
        val prompt: String? = null,
        val ask: LocalAsk? = null
    )

    val MENU: List<MenuEntry> = listOf(
        MenuEntry("What's expiring soon?", query = "what's expiring soon"),
        MenuEntry("What expires today?", query = "what expires today"),
        MenuEntry("Anything already expired?", query = "what has expired"),
        MenuEntry("What's in my fridge?", query = "what is in my fridge"),
        MenuEntry(
            "Add a product (with expiry date)",
            prompt = "Which product do you want to add? For example: Milk",
            ask = LocalAsk.ItemName(LocalAsk.Kind.PRODUCT)
        ),
        MenuEntry(
            "Add to shopping list",
            prompt = "What should I add to your shopping list? For example: 2 eggs",
            ask = LocalAsk.ItemName(LocalAsk.Kind.SHOPPING)
        ),
        MenuEntry("Show my shopping list", query = "show my shopping list"),
        MenuEntry("Show all my products", query = "show my products"),
        MenuEntry(
            "Mark an item as used",
            prompt = "Which item did you use? For example: Curd",
            ask = LocalAsk.ItemName(LocalAsk.Kind.USED)
        ),
        MenuEntry("How much did I waste?", query = "how much did i waste")
    )

    fun isMenuRequest(text: String): Boolean = normalize(text) in setOf("menu", "view menu", "show menu", "options")

    const val OFFLINE_HELP = "You're not connected to the internet, but I can still help with your saved data:\n" +
            "• What's expiring today, tomorrow or this week\n" +
            "• Whether you have something, and when it expires\n" +
            "• What's in your fridge or a category\n" +
            "• Add items to your shopping list or products (with an expiry date)\n" +
            "• Mark something as used, and show how much you wasted\n\n" +
            "For anything else, like recipes and storage tips, please connect to the internet and ask again."

    private val GREETING = Regex("""^(?:hi+|hello+|hey+|hola|namaste|namaskar|good (?:morning|afternoon|evening)|yo|sup)(?: there| assistant| freshtrack)?$""")
    private val THANKS = Regex("""^(?:thanks?|thank you|thx|ty|shukriya|dhanyavaad|dhanyawad)(?: a lot| so much)?$""")
    private val HELP = Regex("""^(?:help|what can you do|what do you do|how does this work|how to use this)$""")

    private fun greeting(q: String): LocalAnswer? = when {
        GREETING.matches(q) -> LocalAnswer(
            "Hi! Ask me what's expiring, whether you have something, or tell me to add an item to your " +
                    "shopping list or products.", precise = true)
        THANKS.matches(q) -> LocalAnswer("You're welcome!", precise = true)
        HELP.matches(q) -> LocalAnswer(
            "I can show what's expiring, find your products, add to your shopping list or products, " +
                    "mark items used and show your waste. With internet I can also suggest recipes and storage tips.",
            precise = true)
        else -> null
    }

    private val ADD_VERB = Regex("""^(?:add|put|insert|save|include|keep|track|note down|write down)\s+""")
    private val EXPIRY_CLAUSE = Regex(
        """(?:^|\s)(?:and\s+)?(?:with\s+)?(?:it\s+|that\s+|which\s+|they\s+)?(?:will\s+)?(?:expires?|expiring|expiry(?:\s+date)?(?:\s+is)?|exp|valid till|best before)\s+(.+)$"""
    )
    private val DEST = Regex(
        """\s+(?:to|in|into|on|at)\s+(?:my |the |our )?(?:(shopping|grocery|groceries|buy|cart)(?: list)?|(products?|inventory|pantry|stock|tracker|items?)(?: list)?|(list))$"""
    )

    private val QTY_CLAUSE = Regex(
        """\s*(?:,|and|with)?\s*\b(?:quantity|qty|count|amount)\s*(?:is|=|:|of)?\s*(\d{1,3})\b"""
    )

    private fun addSomething(original: String, ctx: LocalContext): LocalAnswer? {
        var q = original
        var givenQty: Int? = null
        QTY_CLAUSE.find(q)?.let { m ->
            givenQty = m.groupValues[1].toIntOrNull()?.coerceIn(1, 99)
            q = (q.substring(0, m.range.first) + " " + q.substring(m.range.last + 1)).replace(Regex("\\s+"), " ").trim()
        }
        return addSomethingInner(q, ctx, givenQty)
    }

    private fun addSomethingInner(q: String, ctx: LocalContext, qtyOverride: Int?): LocalAnswer? {
        listOf(
            Regex("""^(?:i |we )?(?:need|want) to buy\s+(.+)$"""),
            Regex("""^(?:remind me to )?buy\s+(.+)$"""),
            Regex("""^(?:shopping|grocery) list (?:me|mein|mai)\s+(.+?)\s+(?:add|daal|dal|likh)\w*(?:\s+\w+)?$"""),
            Regex("""^(.+?)\s+(?:shopping|grocery) list (?:me|mein|mai)\s+(?:add|daal|dal|likh)\w*(?:\s+\w+)?$""")
        ).forEach { pattern ->
            val raw = pattern.find(q)?.groupValues?.get(1) ?: return@forEach
            val (quantity0, name) = splitItem(raw) ?: return null
            val quantity = qtyOverride ?: quantity0
            return shoppingConfirm(name, quantity)
        }

        Regex("""^(.+?)\s+(?:my |the )?(products?|inventory|stock|pantry|tracker)(?: list)?\s+(?:me|mein|mai)\s+(?:add|daal|dal|likh)\w*(?:\s+\w+)?$""")
            .find(q)?.let { m ->
                val (quantity0, name) = splitItem(m.groupValues[1]) ?: return null
                val quantity = qtyOverride ?: quantity0
                return productFlow(name, quantity, null, ctx)
            }

        val verb = ADD_VERB.find(q) ?: return null
        var rest = q.substring(verb.range.last + 1).trim()

        var expiryText: String? = null
        EXPIRY_CLAUSE.find(rest)?.let { m ->
            expiryText = m.groupValues[1].trim()
            rest = rest.substring(0, m.range.first).trim()
        }

        var kind = Dest.NONE
        DEST.find(rest)?.let { m ->
            kind = when {
                m.groups[1] != null -> Dest.SHOPPING
                m.groups[2] != null -> Dest.PRODUCTS
                else -> Dest.GENERIC
            }
            rest = rest.substring(0, m.range.first).trim()
        }

        val (quantity0, name) = splitItem(rest) ?: return null
        val quantity = qtyOverride ?: quantity0
        val date = expiryText?.let { ChatDates.parse(it, ctx.today) }

        return when {
            kind == Dest.SHOPPING -> shoppingConfirm(name, quantity)
            kind == Dest.PRODUCTS -> productFlow(name, quantity, date, ctx)
            date != null -> productFlow(name, quantity, date, ctx)
            expiryText != null -> productFlow(name, quantity, null, ctx)
            else -> destinationAsk(name, quantity)
        }
    }

    private fun destinationAsk(name: String, quantity: Int): LocalAnswer = LocalAnswer(
        text = "Add \"$name\" to your shopping list, or to your products so I can track its " +
                "expiry date? Reply \"shopping\" or \"products\".",
        precise = true,
        ask = LocalAsk.Destination(name, quantity, null)
    )

    fun fromIntent(intent: ChatIntent, ctx: LocalContext): LocalAnswer = when {
        intent.badDate && intent.kind != ChatIntent.Kind.SHOPPING -> LocalAnswer(
            text = "That expiry date is too far away to be right. When does \"${intent.name}\" really expire? " +
                    "For example 27 Dec 2026, \"tomorrow\" or \"in 5 days\".",
            precise = true,
            ask = LocalAsk.Expiry(intent.name, intent.quantity)
        )
        else -> fromKind(intent, ctx)
    }

    private fun fromKind(intent: ChatIntent, ctx: LocalContext): LocalAnswer = when (intent.kind) {
        ChatIntent.Kind.PRODUCT -> productFlow(intent.name, intent.quantity, intent.expiry, ctx)
        ChatIntent.Kind.SHOPPING -> shoppingConfirm(intent.name, intent.quantity)
        ChatIntent.Kind.ITEM ->
            if (intent.expiry != null) productFlow(intent.name, intent.quantity, intent.expiry, ctx)
            else destinationAsk(intent.name, intent.quantity)
    }

    private enum class Dest { SHOPPING, PRODUCTS, GENERIC, NONE }

    private fun shoppingConfirm(name: String, quantity: Int): LocalAnswer {
        val shown = if (quantity > 1) "$quantity x \"$name\"" else "\"$name\""
        return LocalAnswer(
            text = "Add $shown to your shopping list? Reply yes to confirm or no to cancel.",
            action = LocalAction.AddToShopping(name, quantity),
            precise = true
        )
    }

    private fun productFlow(name: String, quantity: Int, date: LocalDate?, ctx: LocalContext): LocalAnswer =
        if (date != null) productConfirm(name, quantity, date)
        else LocalAnswer(
            text = "When does \"$name\" expire? You can say a date like 12/12/2026, or " +
                    "\"tomorrow\", \"day after tomorrow\" or \"in 5 days\".",
            precise = true,
            ask = LocalAsk.Expiry(name, quantity)
        )

    private fun locationFor(name: String, main: String, sub: String): String =
        LocationGuesser.guess(name, if (main == "Food" || main == "Household") sub else main).orEmpty()

    private fun productConfirm(name: String, quantity: Int, date: LocalDate): LocalAnswer {
        val guessed = CategoryGuesser.guess(name) ?: "Other"
        val (main, sub) = ProductCategories.parse(guessed)
        return addProductAnswer(
            LocalAction.AddProduct(
                name = name,
                quantity = quantity,
                expiryDate = ChatDates.format(date),
                category = ProductCategories.pathOf(main, sub),
                location = locationFor(name, main, sub)
            ),
            date
        )
    }

    private fun addProductAnswer(action: LocalAction.AddProduct, date: LocalDate): LocalAnswer {
        val shown = if (action.quantity > 1) "${action.quantity} x \"${action.name}\"" else "\"${action.name}\""
        val details = listOf(ProductCategories.label(action.category), action.location)
            .filter { it.isNotEmpty() }.joinToString(", ")
        val past = if (date.isBefore(LocalDate.now())) " (that date has already passed)" else ""

        return LocalAnswer(
            text = "Add $shown ($details) to your products, expiring ${date.format(DATE_FORMAT)}$past? " +
                    "Reply yes to confirm or no to cancel.",
            action = action,
            precise = true
        )
    }

    fun needsCategory(answer: LocalAnswer): Boolean {
        val action = answer.action as? LocalAction.AddProduct ?: return false
        return ProductCategories.main(action.category) == "Other"
    }

    fun withCategory(answer: LocalAnswer, path: String): LocalAnswer {
        val action = answer.action as? LocalAction.AddProduct ?: return answer
        val date = ChatDates.parse(action.expiryDate, LocalDate.now()) ?: return answer
        val (main, sub) = ProductCategories.parse(path)
        val updated = action.copy(
            category = ProductCategories.pathOf(main, sub),
            location = action.location.ifEmpty { locationFor(action.name, main, sub) }
        )
        return addProductAnswer(updated, date)
    }

    private fun splitItem(text: String): Pair<Int, String>? {
        var t = text.trim()
        var quantity = 1
        Regex("""^(\d{1,2})\s*(?:x\s*)?(.+)$""").find(t)?.let { m ->
            quantity = (m.groupValues[1].toIntOrNull() ?: 1).coerceIn(1, 99)
            t = m.groupValues[2]
        }
        t = t.replace(Regex("^(?:some|a|an|the|more|one|my)\\s+"), "").trim()
        val name = titleCase(t)
        return if (name.isEmpty() || name.length > 40) null else quantity to name
    }

    private val USED_EXPLICIT = listOf(
        Regex("""^mark\s+(.+?)\s+as\s+(?:used|finished|consumed|done|eaten)$"""),
        Regex("""^(?:i |we )?(?:just )?(?:used up|used|finished|consumed)\s+(?:one |a |an |1 |the |my |some )?(.+)$"""),
        Regex("""^(.+?)\s+(?:khatam|khatm)(?: ho (?:gaya|gayi|gya))?$""")
    )
    private val USED_CASUAL = listOf(
        Regex("""^(?:i |we )?(?:just )?(?:ate|drank|had)\s+(?:one |a |an |1 |the |my |some )?(.+)$"""),
        Regex("""^(.+?)\s+(?:kha liya|pi liya)$""")
    )

    fun markUsedAnswer(product: Product): LocalAnswer {
        val left = product.quantity - 1.0
        val after = if (left <= 0.0) "It will be used up." else "${formatQuantity(left)} will be left."
        return LocalAnswer(
            text = "Mark one \"${product.productName.oneLine()}\" as used? $after Reply yes or no.",
            action = LocalAction.MarkUsed(product.syncId, product.productName),
            precise = true
        )
    }

    private fun markUsed(q: String, ctx: LocalContext): LocalAnswer? {
        for ((patterns, explicit) in listOf(USED_EXPLICIT to true, USED_CASUAL to false)) {
            for (pattern in patterns) {
                val name = pattern.find(q)?.groupValues?.get(1)?.trim() ?: continue
                if (name.isEmpty() || NOT_A_NAME.any { it in name }) continue
                val found = findProducts(name, ctx.products)

                if (found.isEmpty()) {
                    return if (explicit && name.length <= 40) {
                        LocalAnswer("I couldn't find \"$name\" in your saved list.", precise = true)
                    } else null
                }

                return markUsedAnswer(found.first())
            }
        }
        return null
    }

    private val STATS_WORDS = listOf(
        "waste", "wasted", "wasting", "used this month", "did i use", "have i used",
        "my stats", "phenka", "phenk diya"
    )

    private fun stats(q: String, ctx: LocalContext): LocalAnswer? {
        if (STATS_WORDS.none { it in q }) return null
        val m = ctx.month ?: return LocalAnswer("I don't have this month's numbers yet.", precise = true)

        fun n(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else String.format(Locale.ENGLISH, "%.1f", v)
        val text = if (m.used == 0.0 && m.wasted == 0.0) {
            "Nothing used or wasted yet this month."
        } else {
            "This month you used ${n(m.used)} and wasted ${n(m.wasted)}. " +
                    "Wasted means removed after the expiry date."
        }
        return LocalAnswer(text, precise = true)
    }

    private fun shoppingList(q: String, ctx: LocalContext): LocalAnswer? {
        val bare = q in setOf("list", "my list", "the list", "show list", "show my list", "see list", "open list", "view list")
        val named = ("shopping list" in q || "grocery list" in q) &&
                listOf("what", "show", "list", "view", "read", "kya", "see").any { it in q }
        if (!bare && !named) return null

        val hint = if (bare) "\n\nFor the products you track, say \"show my products\"." else ""
        if (ctx.shoppingItems.isEmpty()) {
            return LocalAnswer("Your shopping list is empty.$hint", precise = true)
        }
        val items = ctx.shoppingItems.take(MAX_LIST)
        val more = ctx.shoppingItems.size - items.size
        val text = "On your shopping list:\n" + items.joinToString("\n") { "• $it" } +
                (if (more > 0) "\n…and $more more." else "") + hint
        return LocalAnswer(text, precise = true)
    }

    private fun productList(q: String, ctx: LocalContext): LocalAnswer? {
        if (!Regex("""^(?:show|list|view|see|open)\s+(?:me\s+)?(?:all\s+)?(?:my\s+)?(?:products?|inventory|items|stock|tracker)(?: list)?$""")
                .containsMatchIn(q)
        ) return null

        val items = ctx.products.filter { it.quantity > 0.0 }
            .sortedBy { UseFirstSelector.parseExpiry(it.expiryDate) ?: LocalDate.MAX }
        if (items.isEmpty()) return LocalAnswer("You have no saved products yet.", precise = true)
        return LocalAnswer(
            listProducts("You have ${items.size} product${if (items.size == 1) "" else "s"}, soonest expiry first:", items, ctx.today),
            precise = true
        )
    }

    private val PLACES = mapOf(
        "fridge" to listOf("fridge", "refrigerator"),
        "refrigerator" to listOf("fridge", "refrigerator"),
        "freezer" to listOf("freezer"),
        "pantry" to listOf("pantry"),
        "kitchen" to listOf("kitchen"),
        "cupboard" to listOf("cupboard"),
        "bathroom" to listOf("bathroom"),
        "cabinet" to listOf("cabinet"),
        "shelf" to listOf("shelf")
    )

    private fun location(q: String, ctx: LocalContext): LocalAnswer? {
        val place = PLACES.keys.firstOrNull { place ->
            Regex("""(?:\b(?:in|inside|from)\s+(?:my |the |our )?$place\b|\b$place\s+(?:me|mein|mai)\b|^$place\b)""")
                .containsMatchIn(q)
        } ?: return null

        if (listOf("what", "show", "list", "kya", "anything", "which").none { it in q } && !q.startsWith(place)) {
            return null
        }

        val words = PLACES.getValue(place)
        val here = ctx.products
            .filter { p -> p.quantity > 0.0 && words.any { it in p.location.lowercase() } }
            .sortedBy { UseFirstSelector.parseExpiry(it.expiryDate) ?: LocalDate.MAX }

        if (here.isEmpty()) {
            return LocalAnswer("Nothing is saved with the location \"$place\".", precise = true)
        }
        return LocalAnswer(listProducts("In your $place:", here, ctx.today), precise = true)
    }

    private val HAVE_PATTERNS = listOf(
        Regex("""^(?:do|did) (?:i|we) (?:still )?have\s+(?:any |some |a |an )?(.+)$"""),
        Regex("""^(?:is|are) there\s+(?:any |some )?(.+?)(?: in (?:my|the) (?:list|fridge|pantry|kitchen|stock))?$"""),
        Regex("""^have (?:i|we) got\s+(?:any |some )?(.+)$"""),
        Regex("""^kya (?:mere paas |meri list me |ghar me )?(.+?) hai$"""),
        Regex("""^(.+?) hai kya$""")
    )
    private val WHEN_PATTERNS = listOf(
        Regex("""^when (?:does|do|will|is|are)\s+(?:my |the )?(.+?)(?: going to)?\s+(?:expire|expires|expiring|go bad|going bad|spoil)(?:.*)$"""),
        Regex("""^(?:what(?:'s| is)? |whats )?(?:the )?expiry(?: date)? (?:of|for|on)\s+(?:my |the )?(.+)$"""),
        Regex("""^how (?:long|many days)\s+(?:until|till|before|left (?:for|on))\s+(?:my |the )?(.+?)(?: expires?| goes bad| go bad)?$"""),
        Regex("""^(.+?)\s+kab\s+(?:tak\s+)?(?:expire|kharab)\w*(?:\s+\w+)?$""")
    )
    private val NOT_A_NAME = listOf(
        "anything", "something", "expir", "soon", "today", "tomorrow", "week", "month", "everything"
    )

    private fun lookup(q: String, ctx: LocalContext): LocalAnswer? {
        for ((patterns, isHave) in listOf(HAVE_PATTERNS to true, WHEN_PATTERNS to false)) {
            for (pattern in patterns) {
                val name = pattern.find(q)?.groupValues?.get(1)?.trim()
                    ?.replace(Regex("\\s+(?:left|please|right now|at home|in stock)$"), "")
                    ?: continue
                if (name.isEmpty() || name.length > 40 || NOT_A_NAME.any { it in name }) continue
                if (name in setOf("it", "this", "that")) continue

                val found = findProducts(name, ctx.products)
                if (found.isEmpty()) {
                    return LocalAnswer(
                        if (isHave) "No, I couldn't find \"$name\" in your saved list."
                        else "I couldn't find \"$name\" in your saved list.",
                        precise = true
                    )
                }
                val head = if (isHave) "Yes, you have it:" else "Here it is:"
                return LocalAnswer(listProducts(head, found.take(3), ctx.today), precise = true)
            }
        }
        return null
    }

    private val EXPIRY_WORDS = listOf(
        "expire", "expires", "expiring", "going bad", "spoil", "kharab", "use", "eat", "finish", "khana"
    )

    private fun window(q: String, ctx: LocalContext): LocalAnswer? {
        if (Regex("""^(?:it|they|this|that|these|those|will it|will they)\b""").containsMatchIn(q)) return null
        if (EXPIRY_WORDS.none { Regex("\\b$it\\b").containsMatchIn(q) || it in q && it.length > 5 }) return null

        val nDays = Regex("""\b(?:next|in|within|coming)\s+(\d{1,3})\s+days?\b""").find(q)
        val (days, label) = when {
            Regex("""\bday after tomorrow\b|\bparso\b|\bparson\b""").containsMatchIn(q) ->
                2 to "by the day after tomorrow"
            Regex("""\btoday\b|\baaj\b""").containsMatchIn(q) -> 0 to "today"
            Regex("""\btomorrow\b|\bkal\b""").containsMatchIn(q) -> 1 to "by tomorrow"
            nDays != null -> {
                val n = nDays.groupValues[1].toInt()
                n to "in the next $n days"
            }
            "next week" in q -> 14 to "in the next 2 weeks"
            "this week" in q || "in a week" in q || "within a week" in q -> 7 to "within a week"
            "this month" in q -> {
                val end = YearMonth.from(ctx.today).atEndOfMonth()
                ChronoUnit.DAYS.between(ctx.today, end).toInt() to "before the end of this month"
            }
            else -> return null
        }

        val items = ctx.products
            .filter { it.quantity > 0.0 }
            .mapNotNull { p ->
                val d = UseFirstSelector.parseExpiry(p.expiryDate) ?: return@mapNotNull null
                val left = ChronoUnit.DAYS.between(ctx.today, d).toInt()
                if (left in 0..days) left to p else null
            }
            .sortedBy { it.first }
            .map { it.second }

        if (items.isEmpty()) {
            return LocalAnswer("Nothing expires $label.", precise = true)
        }
        return LocalAnswer(listProducts("Expiring $label:", items, ctx.today), precise = true)
    }

    private val CATEGORY_INTENT = Regex("""^(?:show|list|display)\b|\ball my\b|^what\b.*\bdo i have\b""")

    private fun category(q: String, ctx: LocalContext): LocalAnswer? {
        if (!CATEGORY_INTENT.containsMatchIn(q)) return null

        val names = ctx.products
            .flatMap { ProductCategories.parse(it.category).toList() }
            .filter { !it.equals("other", ignoreCase = true) }
            .distinct()

        val hit = names.firstOrNull { name ->
            val key = name.lowercase()
            val singular = key.removeSuffix("s")
            Regex("""\b(?:${Regex.escape(key)}|${Regex.escape(singular)})s?\b""").containsMatchIn(q)
        } ?: return null

        val items = ctx.products
            .filter { p ->
                val (main, sub) = ProductCategories.parse(p.category)
                p.quantity > 0.0 && (main.equals(hit, ignoreCase = true) || sub.equals(hit, ignoreCase = true))
            }
            .sortedBy { UseFirstSelector.parseExpiry(it.expiryDate) ?: LocalDate.MAX }

        return LocalAnswer(listProducts("Your ${hit.lowercase()}:", items, ctx.today), precise = true)
    }

    private fun count(q: String, ctx: LocalContext): LocalAnswer? {
        val asks = listOf("how many", "how much", "number of", "count", "kitne", "kitna").any { it in q } &&
                listOf("product", "item", "thing", "have", "saved", "stock", "saman").any { it in q }
        if (!asks) return null

        val result = UseFirstSelector.select(ctx.products, ctx.today)
        val total = ctx.products.size
        return LocalAnswer(
            "You have $total saved product${if (total == 1) "" else "s"}: " +
                    "${result.useFirst.size} to use soon and ${result.expired.size} already expired."
        )
    }

    private fun expired(q: String, ctx: LocalContext): LocalAnswer? {
        val asks = listOf(
            "expired", "throw", "past date", "gone off", "expire ho gaya", "expire ho gayi",
            "kharab", "phenk", "fek"
        ).any { it in q }
        if (!asks) return null

        val items = UseFirstSelector.select(ctx.products, ctx.today).expired
        if (items.isEmpty()) return LocalAnswer("Nothing in your list has expired.")

        val shown = items.take(MAX_LINES)
        val lines = shown.joinToString("\n") { item ->
            "• ${item.product.productName.oneLine()} - expired " +
                    if (item.daysAgo == 1) "yesterday" else "${item.daysAgo} days ago"
        }
        val more = items.size - shown.size
        return LocalAnswer(
            "Expired. Please check and throw away:\n$lines" + if (more > 0) "\n…and $more more." else ""
        )
    }

    private fun useFirst(q: String, ctx: LocalContext): LocalAnswer? {
        val asks = listOf(
            "use first", "eat first", "expire soon", "expiring", "about to expire", "going bad",
            "what should i use", "what should i eat", "what to eat", "what to use", "what to cook",
            "what should i cook", "pehle use", "pehle khana", "kya khau", "jaldi expire"
        ).any { it in q }
        if (!asks) return null

        val result = UseFirstSelector.select(ctx.products, ctx.today)
        val shown = result.useFirst.take(MAX_LINES)
        if (shown.isEmpty()) return LocalAnswer("Nothing in your list needs using up soon.")

        val lines = shown.joinToString("\n") { item ->
            "• ${item.product.productName.oneLine()} - ${daysText(item.daysLeft)}"
        }
        val more = result.useFirst.size - shown.size
        return LocalAnswer("Use these first:\n$lines" + if (more > 0) "\n…and $more more in your list." else "")
    }

    private val ALIASES = listOf(
        setOf("curd", "yogurt", "yoghurt", "dahi"),
        setOf("milk", "doodh", "dudh"),
        setOf("bread", "pav"),
        setOf("butter", "makhan"),
        setOf("egg", "anda", "ande"),
        setOf("rice", "chawal"),
        setOf("tomato", "tamatar"),
        setOf("potato", "aloo", "alu", "batata"),
        setOf("onion", "pyaz", "pyaaz"),
        setOf("banana", "kela"),
        setOf("apple", "seb"),
        setOf("sugar", "chini", "cheeni"),
        setOf("oil", "tel")
    )
    private val STOP = setOf(
        "a", "an", "the", "my", "some", "any", "of", "one", "left", "more", "in", "list", "at",
        "home", "still", "is", "are", "i", "have", "kya", "hai", "mere", "paas", "ka", "ki", "ke"
    )

    fun findProducts(query: String, products: List<Product>): List<Product> {
        val wanted = tokens(query)
        if (wanted.isEmpty()) return emptyList()

        return products
            .filter { it.quantity > 0.0 }
            .filter { p ->
                val have = tokens(p.productName)
                wanted.all { w -> have.any { sameWord(w, it) } }
            }
            .sortedBy { UseFirstSelector.parseExpiry(it.expiryDate) ?: LocalDate.MAX }
    }

    private fun tokens(text: String): List<String> =
        text.lowercase()
            .split(Regex("[^a-z]+"))
            .filter { it.isNotEmpty() && it !in STOP }
            .map { singular(it) }

    private fun singular(word: String): String = when {
        word.length > 4 && word.endsWith("ies") -> word.dropLast(3) + "y"
        word.length > 3 && word.endsWith("s") && !word.endsWith("ss") -> word.dropLast(1)
        else -> word
    }

    private fun sameWord(a: String, b: String): Boolean {
        if (a == b) return true
        if (ALIASES.any { a in it && b in it }) return true
        if (minOf(a.length, b.length) >= 4 && (a.startsWith(b) || b.startsWith(a))) return true
        val allowed = when {
            maxOf(a.length, b.length) >= 8 -> 2
            maxOf(a.length, b.length) >= 4 -> 1
            else -> 0
        }
        return allowed > 0 && editDistance(a, b) <= allowed
    }

    private fun editDistance(a: String, b: String): Int {
        var before = IntArray(b.length + 1)
        var prev = IntArray(b.length + 1) { it }
        for (i in 1..a.length) {
            val cur = IntArray(b.length + 1)
            cur[0] = i
            for (j in 1..b.length) {
                cur[j] = minOf(
                    prev[j] + 1,
                    cur[j - 1] + 1,
                    prev[j - 1] + if (a[i - 1] == b[j - 1]) 0 else 1
                )

                if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                    cur[j] = minOf(cur[j], before[j - 2] + 1)
                }
            }
            before = prev
            prev = cur
        }
        return prev[b.length]
    }

    private fun listProducts(head: String, products: List<Product>, today: LocalDate): String {
        val shown = products.take(MAX_LIST)
        val lines = shown.joinToString("\n") { p -> "• " + describe(p, today) }
        val more = products.size - shown.size
        return head + "\n" + lines + if (more > 0) "\n…and $more more." else ""
    }

    private fun describe(p: Product, today: LocalDate): String {
        val expiry = UseFirstSelector.parseExpiry(p.expiryDate)
        val whenText = if (expiry == null) "expiry date unknown" else {
            val left = ChronoUnit.DAYS.between(today, expiry).toInt()
            daysText(left) + " (" + expiry.format(DATE_FORMAT) + ")"
        }
        val qty = if (p.quantity > 1.0) ", qty ${formatQuantity(p.quantity)}" else ""
        val place = if (p.location.isNotBlank()) ", in ${p.location.oneLine()}" else ""
        return "${p.productName.oneLine()} - $whenText$qty$place"
    }

    private fun daysText(left: Int): String = when {
        left < 0 -> "expired ${-left} day${if (-left == 1) "" else "s"} ago"
        left == 0 -> "expires today"
        left == 1 -> "expires tomorrow"
        else -> "expires in $left days"
    }

    private fun formatQuantity(v: Double): String =
        if (v % 1.0 == 0.0) v.toInt().toString() else String.format(Locale.ENGLISH, "%.1f", v)

    private fun titleCase(text: String): String =
        text.split(" ").filter { it.isNotEmpty() }
            .joinToString(" ") { w -> w.replaceFirstChar { it.uppercase() } }

    private val DEVANAGARI = listOf(
        "शॉपिंग लिस्ट" to "shopping list", "प्रोडक्ट लिस्ट" to "product list",
        "जोड़ दो" to "add", "जोड़ो" to "add", "जोड़ें" to "add", "जोड़" to "add", "ऐड" to "add",
        "डाल दो" to "add", "डालो" to "add", "एक्सपायर" to "expire", "परसों" to "parso",
        "शॉपिंग" to "shopping", "लिस्ट" to "list", "प्रोडक्ट" to "product",
        "दूध" to "milk", "दही" to "curd", "पनीर" to "paneer", "अंडे" to "egg", "अंडा" to "egg",
        "ब्रेड" to "bread", "चावल" to "rice", "मक्खन" to "butter", "घी" to "ghee",
        "चीनी" to "sugar", "तेल" to "oil", "आटा" to "atta", "दाल" to "dal", "आलू" to "aloo",
        "प्याज" to "onion", "टमाटर" to "tomato", "केला" to "banana", "सेब" to "apple",
        "फ्रिज" to "fridge", "फ्रीजर" to "freezer", "खत्म" to "khatam", "हाँ" to "haan",
        "हां" to "haan", "नहीं" to "nahi", "करो" to "karo", "कर दो" to "kar do", "में" to "me",
        "क्या" to "kya", "कब" to "kab", "है" to "hai", "कल" to "kal", "आज" to "aaj",
        "बाद" to "baad", "दिन" to "din", "हफ्ते" to "hafte", "महीने" to "mahine"
    ).sortedByDescending { it.first.length }

    private fun normalize(text: String): String {
        var t = text.lowercase().replace('’', '\'')
        if (t.any { it in 'ऀ'..'ॿ' }) {
            for ((hindi, roman) in DEVANAGARI) t = t.replace(hindi, " $roman ")
        }
        return t.replace(Regex("[?!.,;:]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun command(q: String): String {
        var t = q
        var changed = true
        while (changed) {
            changed = false
            for (pattern in FILLER_START) {
                val next = pattern.replace(t, "")
                if (next != t) { t = next.trim(); changed = true }
            }
            for (pattern in FILLER_END) {
                val next = pattern.replace(t, "")
                if (next != t) { t = next.trim(); changed = true }
            }
        }
        return t
    }

    private val FILLER_START = listOf(
        Regex("""^(?:hey|hi|hello|hii|ok|okay|so|um|uh|well|please|pls|plz|kindly|just|also|and|then|now|actually|btw|yaar|bhai)\s+"""),
        Regex("""^(?:could|can|would|will)\s+you(?:\s+please|\s+pls|\s+kindly)?\s+"""),
        Regex("""^(?:i\s+(?:want|would like|'d like|wanna)\s+you\s+to)\s+"""),
        Regex("""^(?:i\s+(?:want|would like|'d like|wanna)\s+to)\s+(?=(?:add|put|save|track|see|check|know)\b)"""),
        Regex("""^(?:go ahead and|let's|lets)\s+"""),
        Regex("""^(?:tell me|let me know|i want to know|i wanna know|do you know)(?:\s+if|\s+whether)?\s+""")
    )
    private val FILLER_END = listOf(
        Regex("""\s+(?:please|pls|plz|thanks|thank you|thx|for me|now|right now|ok|okay|na|yaar|bhai)$""")
    )

    private fun String.oneLine() = replace(Regex("\\s+"), " ").trim()
}