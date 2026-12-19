package com.freshtrack.ocr.data

import android.util.Log
import com.freshtrack.ocr.BuildConfig
import android.content.Context
import com.freshtrack.ocr.LocalAction
import com.freshtrack.ocr.LocalContext
import com.freshtrack.ocr.StockRules
import com.freshtrack.ocr.UseFirstSelector
import com.freshtrack.ocr.WasteStats
import com.freshtrack.ocr.sync.SyncWorker
import java.time.YearMonth
import com.freshtrack.ocr.auth.CurrentUserProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

sealed class ChatResult {
    data class Reply(val text: String) : ChatResult()
    data class Failure(val message: String, val offline: Boolean = false) : ChatResult()
}

class ChatRepository(
    private val productDao: ProductDao,
    private val shoppingDao: ShoppingItemDao,
    private val consumptionDao: ConsumptionEventDao,
    private val appContext: Context,
    private val service: GeminiService = GeminiClient.service,
    private val apiKey: String = GeminiClient.credential
) {
    private val inventory by lazy { InventoryRepository(appContext) }

    suspend fun loadLocalContext(): LocalContext = withContext(Dispatchers.IO) {
        val userId = CurrentUserProvider.getUserId()
            ?: return@withContext LocalContext(products = emptyList())

        val products = inventory.products()
        val shopping = inventory.items()
            .filter { !it.isPurchased }
            .map { it.itemName }
        val month = try {
            if (inventory.scope.householdId != null) null else WasteStats.forMonth(
                YearMonth.now(),
                productDao.getAllProductsIncludingDeleted(userId),
                consumptionDao.getAllEvents(userId)
            )
        } catch (e: Exception) {
            null
        }
        LocalContext(products = products, month = month, shoppingItems = shopping)
    }

    suspend fun execute(action: LocalAction, chosen: com.freshtrack.ocr.InventoryScope? = null): String = withContext(Dispatchers.IO) {
        val userId = CurrentUserProvider.getUserId()
            ?: return@withContext "Please log in or continue as a guest first."

        try {
            val access = chosen?.let { InventoryRepository(appContext, it) } ?: inventory
            val target = access.scope
            access.requireAccess()
            val now = System.currentTimeMillis()
            val where = if (target.householdId == null) "your personal inventory"
            else "${com.freshtrack.ocr.auth.HouseholdSession.cached(appContext, userId)?.name?.ifBlank { null } ?: "your household"} (shared)"
            val message = when (action) {
                is LocalAction.AddToShopping -> {
                    shoppingDao.insertItem(
                        ShoppingItem(
                            itemName = action.name,
                            quantity = action.quantity.toDouble(),
                            userId = userId,
                            householdId = target.householdId,
                            updatedAt = now
                        )
                    )
                    "Added \"${action.name}\" to the shopping list in $where."
                }

                is LocalAction.AddProduct -> {
                    productDao.insertProduct(
                        Product(
                            productName = action.name,
                            expiryDate = action.expiryDate,
                            rawOcrText = "",
                            category = action.category,
                            location = action.location,
                            userId = userId,
                            householdId = target.householdId,
                            quantity = action.quantity.toDouble(),
                            updatedAt = now
                        )
                    )
                    "Added \"${action.name}\" to $where, expiring ${action.expiryDate}."
                }

                is LocalAction.UpdateProduct -> {
                    val product = productDao.getProductBySyncId(action.productSyncId)
                    if (product == null || product.deletedAt != null || !target.contains(product.userId, product.householdId)) {
                        return@withContext "I couldn't find that product any more."
                    }
                    val changed = when (action.field) {
                        "quantity" -> product.copy(quantity = action.number, quantityUnit = action.unit)
                        "location" -> product.copy(location = action.value)
                        "expiry" -> product.copy(expiryDate = action.value)
                        "category" -> product.copy(category = action.value)
                        "name" -> product.copy(productName = action.value)
                        else -> return@withContext "I can't change that."
                    }
                    productDao.updateProduct(changed.copy(updatedAt = now))
                    "Updated \"${changed.productName.trim()}\"."
                }

                is LocalAction.MarkUsed -> {
                    val product = productDao.getProductBySyncId(action.productSyncId)
                    if (product == null || product.deletedAt != null || !target.contains(product.userId, product.householdId)) {
                        return@withContext "I couldn't find that product any more."
                    }
                    val result = StockRules.consume(product.quantity, com.freshtrack.ocr.QuantityUnits.step(product.quantityUnit))
                    if (result.consumed <= 0.0) return@withContext "Nothing left to use."

                    productDao.updateProduct(
                        product.copy(
                            quantity = result.remaining,
                            deletedAt = if (result.usedUp) now else null,
                            updatedAt = now
                        )
                    )
                    consumptionDao.insertEvent(
                        ConsumptionEvent(
                            productSyncId = product.syncId,
                            userId = userId,
                            quantity = result.consumed,
                            quantityUnit = product.quantityUnit,
                            consumedAt = now
                        )
                    )
                    if (result.usedUp) "\"${action.productName}\" used up."
                    else "Used one \"${action.productName}\"."
                }
            }

            if (userId != CurrentUserProvider.GUEST_USER_ID) {
                SyncWorker.enqueueOneTimeSync(appContext)
            }
            message
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "execute failed", e)
            "Sorry, I couldn't save that. Please try again."
        }
    }

    suspend fun send(
        history: List<ChatContent>,
        sharePantry: Boolean
    ): ChatResult = withContext(Dispatchers.IO) {
        if (apiKey.isBlank()) {
            return@withContext ChatResult.Failure(
                "The chatbot isn't set up in this build. " +
                        "Add GEMINI_API_KEY to local.properties and rebuild."
            )
        }

        val turns = history.takeLast(MAX_TURNS)
            .dropWhile { it.role != ROLE_USER }

        if (turns.isEmpty()) {
            return@withContext ChatResult.Failure(
                "There is nothing to send yet."
            )
        }

        try {
            val request = ChatRequest(
                systemInstruction = buildSystemInstruction(sharePantry),
                contents = turns
            )

            var usedModel = MODEL
            var response = service.chat(usedModel, request)

            if (response.code() in RETRYABLE) {
                delay(1500)
                response = service.chat(usedModel, request)
            }

            if (response.code() in RETRYABLE && BACKUP_MODEL != MODEL) {
                usedModel = BACKUP_MODEL
                response = service.chat(usedModel, request)
            }

            if (!response.isSuccessful) {
                val body = response.errorBody()?.string()

                Log.w(
                    TAG,
                    "chat failed ($usedModel): ${response.code()} $body"
                )

                val base = describeHttpError(response.code())

                return@withContext ChatResult.Failure(
                    if (BuildConfig.DEBUG) {
                        "$base\n[${response.code()}] ${apiErrorReason(body)}"
                    } else {
                        base
                    }
                )
            }

            val text = response.body()
                ?.candidates?.firstOrNull()
                ?.content?.parts
                ?.mapNotNull { it.text }
                ?.joinToString("")
                ?.trim()
                .orEmpty()

            if (text.isBlank()) {
                ChatResult.Failure(
                    "I couldn't come up with an answer to that. Try rephrasing it."
                )
            } else {
                ChatResult.Reply(cleanFormatting(text))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.e(TAG, "chat network failure", e)
            ChatResult.Failure(
                "No internet connection. Check your network and try again.",
                offline = true
            )
        } catch (e: Exception) {
            Log.e(TAG, "chat unexpected failure", e)
            ChatResult.Failure(
                "Something went wrong. Please try again."
            )
        }
    }

    private suspend fun buildSystemInstruction(
        sharePantry: Boolean
    ): ChatSystemInstruction {
        val today = LocalDate.now()
            .format(
                DateTimeFormatter.ofPattern(
                    "dd MMM yyyy",
                    Locale.ENGLISH
                )
            )

        val pantry = when {
            !sharePantry ->
                "The user has chosen NOT to share their product list. If they ask about " +
                        "their own products, tell them to turn on \"Use my product list\" " +
                        "at the top of the screen."

            else -> {
                val userId = CurrentUserProvider.getUserId()

                if (userId == null) {
                    "Please log in to use your product list."
                } else {
                    val products = inventory.products()
                        .take(MAX_PRODUCTS)

                    if (products.isEmpty()) {
                        "The user has not saved any products yet."
                    } else {
                        products.joinToString("\n") { product ->
                            "- ${product.productName.oneLine()} | " +
                                    "${product.category.oneLine()} " +
                                    "| expires: ${product.expiryDate.oneLine()}"
                        } + useFirstSection(products)
                    }
                }
            }
        }

        val prompt = """
            You are FreshTrack Assistant, a friendly helper inside an Android app that tracks
            the expiry dates of household products (food, cosmetics, medicines, pet supplies).

            Today's date is $today.

            What you help with: food storage and shelf life, what to use first, meal ideas
            using the user's items, shopping suggestions, reducing waste, and how to read
            expiry labels (for example "best before" vs "use by"). If a question is unrelated,
            politely say you can only help with these topics.

            Style: reply in plain text only. Do not use markdown, asterisks or headings.
            Keep answers short (under about 120 words) unless the user asks for a recipe.
            If you list things, put each on its own line starting with "• ".

            Safety rules:
            - Never say an expired or doubtful food, medicine or cosmetic is definitely safe.
              When unsure, advise throwing it away.
            - For medicines, tell the user to ask a pharmacist or doctor.
            - Do not invent expiry dates. If something is not in the list below, say you
              don't know.

            When the user asks what to cook, eat or use first, use the "USE FIRST" list below
            (it is already sorted by expiry) and prefer the items at the top. Never suggest
            anything from the "ALREADY EXPIRED" list. If there is no food in the list, say so.

            The user's saved products follow. Dates are exactly as the user typed or scanned
            them and the formats vary. Read "06/28" as June 2028, "SEP 26" as September 2026,
            and a date with only a month and year as the last day of that month.
        """.trimIndent()

        return ChatSystemInstruction(
            parts = listOf(
                GeminiPart("$prompt\n\n$pantry")
            )
        )
    }

    private fun useFirstSection(products: List<Product>): String {
        val result = UseFirstSelector.select(products)
        val out = StringBuilder()

        val foodToUse = result.useFirst.filter { it.isFood }

        if (foodToUse.isNotEmpty()) {
            out.append("\n\nUSE FIRST (food that is still good, soonest expiry first):")
            foodToUse.take(MAX_USE_FIRST).forEach { item ->
                out.append("\n- ${item.product.productName.oneLine()} | ")
                out.append(
                    when (item.daysLeft) {
                        0 -> "expires today"
                        1 -> "expires tomorrow"
                        else -> "expires in ${item.daysLeft} days"
                    }
                )
            }
        }

        if (result.expired.isNotEmpty()) {
            out.append("\n\nALREADY EXPIRED (never suggest eating or using these):")
            result.expired.take(MAX_USE_FIRST).forEach { item ->
                out.append("\n- ${item.product.productName.oneLine()} | expired ${item.daysAgo} days ago")
            }
        }

        return out.toString()
    }

    private fun cleanFormatting(text: String): String =
        text
            .replace("**", "")
            .replace(Regex("(?m)^[ \\t]*[*-][ \\t]+"), "• ")
            .replace(Regex("(?m)^#{1,6}[ \\t]*"), "")
            .trim()

    private fun String.oneLine(): String =
        replace(Regex("\\s+"), " ").trim()

    private fun apiErrorReason(body: String?): String =
        try {
            com.google.gson.JsonParser.parseString(body)
                .asJsonObject
                .getAsJsonObject("error")
                .get("message")
                .asString
                .take(300)
        } catch (e: Exception) {
            body.orEmpty().take(300)
        }

    private fun describeHttpError(code: Int): String =
        when (code) {
            429 ->
                "You've reached the free-tier limit for now. Wait a minute and try again."

            400, 403 ->
                "Gemini refused the request. Check that your API key is valid."

            404 ->
                "The AI model is no longer available."

            in 500..599 ->
                "Gemini is busy right now. Please try again shortly."

            else ->
                "The assistant is unavailable right now."
        }

    companion object {
        private const val TAG = "FreshTrackChat"

        private val MODEL = BuildConfig.GEMINI_CHAT_MODEL
        private const val BACKUP_MODEL = "gemini-3.5-flash-lite"

        private val RETRYABLE = setOf(429, 500, 502, 503, 504)

        private const val ROLE_USER = "user"

        private const val MAX_TURNS = 20

        private const val MAX_PRODUCTS = 60

        private const val MAX_USE_FIRST = 10
    }
}