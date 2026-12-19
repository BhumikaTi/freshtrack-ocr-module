package com.freshtrack.ocr.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.freshtrack.ocr.LocalAction
import com.freshtrack.ocr.UserNames
import com.freshtrack.ocr.auth.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonPrimitive
import com.freshtrack.ocr.ChatGuide
import com.freshtrack.ocr.ChatIntentParser
import com.freshtrack.ocr.GuideState
import com.freshtrack.ocr.GuideStep
import com.freshtrack.ocr.LocalAnswer
import com.freshtrack.ocr.LocalAsk
import com.freshtrack.ocr.LocalAssistant
import com.freshtrack.ocr.data.AIResult
import com.freshtrack.ocr.data.CategorySuggester
import com.freshtrack.ocr.data.GeminiAIService
import com.freshtrack.ocr.data.ChatContent
import com.freshtrack.ocr.data.ChatMessage
import com.freshtrack.ocr.data.ChatRepository
import com.freshtrack.ocr.data.ChatResult
import com.freshtrack.ocr.data.ChatRole
import com.freshtrack.ocr.data.GeminiPart
import com.freshtrack.ocr.data.ProductDatabase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout

class ChatViewModel(application: Application) : AndroidViewModel(application) {
    private val repository = ChatRepository(
        productDao = ProductDatabase.getDatabase(application).productDao(),
        shoppingDao = ProductDatabase.getDatabase(application).shoppingItemDao(),
        consumptionDao = ProductDatabase.getDatabase(application).consumptionEventDao(),
        appContext = application.applicationContext
    )

    private var pendingAction: LocalAction? = null

    private var pendingAsk: LocalAsk? = null

    private var choiceHandler: (suspend (Int, String) -> Unit)? = null

    private var choiceMessageId: Long = -1L

    private var guideState: GuideState? = null

    private var guideTyped = false

    private val history = mutableListOf<ChatContent>()
    private var nextId = 0L

    private val _messages = MutableStateFlow(listOf(welcomeMessage()))
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _sending = MutableStateFlow(false)
    val sending: StateFlow<Boolean> = _sending.asStateFlow()

    var sharePantry: Boolean = false

    fun send(text: String, shownAs: String = text) {
        val clean = text.trim()
        if (clean.isEmpty() || _sending.value) return

        _sending.value = true
        clearChoices()

        val loading = ChatMessage(
            id = nextId++,
            role = ChatRole.ASSISTANT,
            text = "Thinking…",
            isLoading = true
        )

        _messages.update {
            it + ChatMessage(nextId++, ChatRole.USER, shownAs.trim()) + loading
        }

        viewModelScope.launch {
            val ctx = repository.loadLocalContext()

            if (guideTyped) {
                if (LocalAssistant.isNo(clean)) {
                    guideTyped = false
                    guideState = null
                    showText(loading.id, "OK, cancelled. Nothing was changed.")
                    return@launch
                }
                val step = ChatGuide.typed(guideState, clean, ctx)
                guideTyped = false
                if (step != null) {
                    showStep(loading.id, step, clean)
                    return@launch
                }
                guideState = null
            }

            val ask = pendingAsk
            if (ask != null) {
                pendingAsk = null
                val answer = LocalAssistant.continueAsk(ask, clean, ctx)
                if (answer != null) {
                    finishLocal(loading.id, answer)
                    return@launch
                }
                if (ask is LocalAsk.Expiry || ask is LocalAsk.Destination) {
                    val understood = understandWithAi(clean, ctx.today, ask)
                    if (understood != null) {
                        finishLocal(loading.id, understood)
                        return@launch
                    }
                }
            }

            val action = pendingAction
            if (action != null) {
                pendingAction = null
                if (LocalAssistant.isYes(clean)) {
                    showText(loading.id, repository.execute(action))
                    return@launch
                }
                if (LocalAssistant.isNo(clean)) {
                    showText(loading.id, "OK, cancelled. Nothing was changed.")
                    return@launch
                }
            }

            if (LocalAssistant.isMenuRequest(clean)) {
                replace(loading.id, ChatMessage(loading.id, ChatRole.ASSISTANT, MENU_TEXT, showMenu = true))
                _sending.value = false
                return@launch
            }

            val local = LocalAssistant.reply(clean, ctx)
            if (local?.action == null && ChatIntentParser.looksLikeAdd(clean)) {
                val understood = understandWithAi(clean, ctx.today, null)
                if (understood != null) {
                    finishLocal(loading.id, understood)
                    return@launch
                }
            }
            if (local != null && (local.precise || local.action != null || local.ask != null)) {
                finishLocal(loading.id, local)
                return@launch
            }

            history += ChatContent(ROLE_USER, listOf(GeminiPart(clean)))
            when (val result = repository.send(history.toList(), sharePantry)) {
                is ChatResult.Reply -> {
                    history += ChatContent(ROLE_MODEL, listOf(GeminiPart(result.text)))
                    replace(loading.id, ChatMessage(loading.id, ChatRole.ASSISTANT, result.text))
                }

                is ChatResult.Failure -> {
                    history.removeAt(history.lastIndex)
                    if (local != null) {
                        showText(loading.id, LocalAssistant.FALLBACK_NOTE + local.text)
                    } else if (result.offline) {
                        replace(
                            loading.id,
                            ChatMessage(loading.id, ChatRole.ASSISTANT, OFFLINE_TEXT, showMenu = true)
                        )
                        _sending.value = false
                    } else {
                        replace(
                            loading.id,
                            ChatMessage(loading.id, ChatRole.ASSISTANT, result.message, isError = true)
                        )
                    }
                }
            }
            _sending.value = false
        }
    }

    private suspend fun understandWithAi(text: String, today: java.time.LocalDate, ask: LocalAsk?): LocalAnswer? {
        if (!AiScanSettings.isOnline(getApplication<Application>())) return null
        val pendingName = when (ask) {
            is LocalAsk.Expiry -> ask.name
            is LocalAsk.Destination -> ask.name
            else -> null
        }
        return try {
            val result = withTimeout(8000L) {
                GeminiAIService().generate(ChatIntentParser.prompt(text, today, pendingName))
            }
            if (result !is AIResult.Text) return null
            var intent = ChatIntentParser.parse(result.text, today, pendingName) ?: return null
            if (ask is LocalAsk.Expiry && intent.quantity == 1 && intent.name.equals(ask.name, true)) {
                intent = intent.copy(quantity = ask.quantity)
            }
            if (ask is LocalAsk.Destination && intent.quantity == 1 && intent.name.equals(ask.name, true)) {
                intent = intent.copy(quantity = ask.quantity)
            }
            LocalAssistant.fromIntent(intent, repository.loadLocalContext())
        } catch (e: CancellationException) {
            if (e is kotlinx.coroutines.TimeoutCancellationException) null else throw e
        } catch (e: Exception) {
            null
        }
    }

    private suspend fun finishLocal(id: Long, answer: LocalAnswer) {
        var shown = answer
        if (LocalAssistant.needsCategory(answer)) {
            val action = answer.action as LocalAction.AddProduct
            val guess = CategorySuggester.suggest(getApplication<Application>(), action.name)
            if (guess != null) shown = LocalAssistant.withCategory(answer, guess)
        }
        pendingAction = shown.action
        pendingAsk = shown.ask

        val options = scopeOptions()
        val action = shown.action
        if (options != null && action != null && (action is LocalAction.AddToShopping || action is LocalAction.AddProduct)) {
            val ending = Regex("""\?\s*Reply yes to confirm or no to cancel\.$""")
            val tail = if (action is LocalAction.AddProduct) ", in:" else " in:"
            val question = if (ending.containsMatchIn(shown.text)) shown.text.replace(ending, tail)
            else shown.text + "\nSave it in:"
            showChoices(id, question, options.map { it.first }) { index, _ ->
                val loadingId = thinking(options[index].first)
                pendingAction = null
                showText(loadingId, repository.execute(action, options[index].second))
            }
            return
        }
        if (action != null && (action is LocalAction.MarkUsed || action is LocalAction.UpdateProduct)) {
            val question = shown.text.replace(Regex("""\s*Reply yes or no\.$"""), "")
            showChoices(id, question, listOf("Yes", "No")) { index, label ->
                val loadingId = thinking(label)
                pendingAction = null
                if (index == 0) showText(loadingId, repository.execute(action))
                else showText(loadingId, "OK, cancelled. Nothing was changed.")
            }
            return
        }
        showText(id, shown.text)
    }

    private fun scopeOptions(): List<Pair<String, com.freshtrack.ocr.InventoryScope>>? {
        val userId = com.freshtrack.ocr.auth.CurrentUserProvider.getUserId() ?: return null
        val household = com.freshtrack.ocr.auth.HouseholdSession.cached(getApplication<Application>(), userId)
            ?: return null
        val name = household.name.ifBlank { "Household" }
        return listOf(
            "Personal inventory" to com.freshtrack.ocr.InventoryScope(userId, null),
            "$name inventory" to com.freshtrack.ocr.InventoryScope(userId, household.id)
        )
    }

    private fun clearChoices() {
        choiceHandler = null
        choiceMessageId = -1L
        _messages.update { list -> list.map { if (it.choices.isEmpty()) it else it.copy(choices = emptyList()) } }
    }

    private fun showChoices(id: Long, text: String, labels: List<String>, handler: suspend (Int, String) -> Unit) {
        choiceHandler = handler
        choiceMessageId = id
        replace(id, ChatMessage(id, ChatRole.ASSISTANT, text, choices = labels))
        _sending.value = false
    }

    private fun thinking(userText: String): Long {
        val loading = ChatMessage(nextId++, ChatRole.ASSISTANT, "Thinking…", isLoading = true)
        _messages.update { it + ChatMessage(nextId++, ChatRole.USER, userText) + loading }
        return loading.id
    }

    fun pickChoice(messageId: Long, index: Int) {
        if (_sending.value) return
        val handler = choiceHandler ?: return
        if (messageId != choiceMessageId) return
        val label = _messages.value.firstOrNull { it.id == messageId }?.choices?.getOrNull(index) ?: return
        clearChoices()
        _sending.value = true
        viewModelScope.launch { handler(index, label) }
    }

    fun openGuide() {
        if (_sending.value) return
        clearChoices()
        pendingAction = null
        pendingAsk = null
        guideState = null
        guideTyped = false
        val id = nextId++
        _messages.update { it + ChatMessage(id, ChatRole.ASSISTANT, "") }
        showStep(id, ChatGuide.root(), "")
    }

    private fun showStep(id: Long, step: GuideStep, userText: String) {
        guideState = step.state
        guideTyped = step.typed
        when {
            step.query != null -> {
                _messages.update { list ->
                    list.filter { it.id != id && !(it.id == id + 1 && it.role == ChatRole.USER) }
                }
                _sending.value = false
                send(step.query, shownAs = userText.ifBlank { step.query })
            }
            step.answer != null -> viewModelScope.launch { finishLocal(id, step.answer) }
            step.choices.isNotEmpty() -> {
                val state = step.state
                val values = step.choices.map { it.value }
                showChoices(id, step.text, step.choices.map { it.label }) { index, label ->
                    val loadingId = thinking(label)
                    val ctx = repository.loadLocalContext()
                    showStep(loadingId, ChatGuide.choose(state, values[index], ctx), label)
                }
            }
            else -> {
                pendingAsk = step.ask
                showText(id, step.text)
            }
        }
    }

    private fun showText(id: Long, text: String) {
        replace(id, ChatMessage(id, ChatRole.ASSISTANT, text))
        _sending.value = false
    }

    fun newChat() {
        if (_sending.value) return
        history.clear()
        pendingAction = null
        pendingAsk = null
        clearChoices()
        guideState = null
        guideTyped = false
        _messages.value = listOf(welcomeMessage())
    }

    private fun replace(id: Long, replacement: ChatMessage) {
        _messages.update { list -> list.map { if (it.id == id) replacement else it } }
    }

    private fun welcomeMessage(): ChatMessage {
        val name = userFirstName()
        val hi = if (name != null) "Hi, $name!" else "Hi!"
        val offline = !AiScanSettings.isOnline(getApplication<Application>())

        return if (offline) {
            ChatMessage(
                id = nextId++,
                role = ChatRole.ASSISTANT,
                text = "$hi I'm FreshTrack AI \uD83C\uDF3F\n" +
                        "You're offline right now, but I can still help with your saved items. " +
                        "Tap View Menu to choose what to do. For recipes and tips, connect to the internet.",
                showMenu = true
            )
        } else {
            ChatMessage(
                id = nextId++,
                role = ChatRole.ASSISTANT,
                text = "$hi I'm FreshTrack AI \uD83C\uDF3F\n" +
                        "I help you track expiry dates, waste less food and plan meals. " +
                        "Ask me anything, or tell me to add something to your lists."
            )
        }
    }

    private fun userFirstName(): String? = try {
        val user = SupabaseClientProvider.client.auth.currentUserOrNull()
        val saved = listOf("full_name", "name", "display_name").firstNotNullOfOrNull { key ->
            user?.userMetadata?.get(key)?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }
        UserNames.firstName(saved, user?.email)
    } catch (e: Exception) {
        null
    }

    private companion object {
        const val MENU_TEXT = "Here's what I can do. Tap View Menu and pick one."
        const val OFFLINE_TEXT = "You're not connected to the internet, so I can't answer that one. " +
                "I can still help with your saved items. Tap View Menu to choose, " +
                "or connect to the internet for recipes and tips."
        const val ROLE_USER = "user"
        const val ROLE_MODEL = "model"
    }
}