package com.freshtrack.ocr.data

import android.content.Context
import com.freshtrack.ocr.CategoryAnswer
import com.freshtrack.ocr.CategoryGuesser
import com.freshtrack.ocr.ui.AiScanSettings
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

object CategorySuggester {

    private const val TIMEOUT_MS = 6000L
    private val cache = ConcurrentHashMap<String, String>()

    suspend fun suggest(
        context: Context,
        productName: String,
        ai: AIService = GeminiAIService()
    ): String? {
        CategoryGuesser.guess(productName)?.let { return it }

        val key = productName.trim().lowercase()
        if (key.length < 3 || key.length > 60) return null

        cache[key]?.let { return it.ifEmpty { null } }
        if (!AiScanSettings.isOnline(context)) return null

        return try {
            val result = withTimeout(TIMEOUT_MS) { ai.generate(CategoryAnswer.prompt(productName)) }
            if (result !is AIResult.Text) return null
            val path = CategoryAnswer.parse(result.text)
            cache[key] = path.orEmpty()
            path
        } catch (e: TimeoutCancellationException) {
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        }
    }
}