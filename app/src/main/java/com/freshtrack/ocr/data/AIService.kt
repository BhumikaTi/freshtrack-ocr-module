package com.freshtrack.ocr.data

import android.util.Log
import com.freshtrack.ocr.BuildConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.IOException

/** Why an AI request did not give an answer. Screens turn these into friendly messages. */
enum class AIFailure {
    NOT_CONFIGURED,   // no key (direct mode) or proxy not set up
    RATE_LIMITED,     // too many requests (Gemini 429 or the per-user limit)
    OFFLINE,          // no internet
    UNAVAILABLE       // any other problem on the AI side
}

sealed class AIResult {
    /** [groundedBySearch] is true only if Google Search really returned sources. */
    data class Text(val text: String, val groundedBySearch: Boolean = false) : AIResult()
    data class Failure(val reason: AIFailure, val message: String) : AIResult()
}

/**
 * The one door the app uses to ask an AI a question.
 *
 * Screens depend on this interface, not on Gemini. To change provider, or to add a local
 * offline fallback, write another implementation; the screens do not change.
 */
interface AIService {
    suspend fun generate(prompt: String, useSearch: Boolean = false): AIResult
}

/**
 * Gemini behind [AIService]. Works in both modes of [GeminiClient]: directly, or through the
 * Supabase Edge Function. Retries once on a temporary error, then tries the backup model.
 */
class GeminiAIService(
    private val service: GeminiService = GeminiClient.service,
    private val credential: () -> String = { GeminiClient.credential }
) : AIService {

    override suspend fun generate(prompt: String, useSearch: Boolean): AIResult {
        if (credential().isBlank()) {
            return AIResult.Failure(
                AIFailure.NOT_CONFIGURED,
                "AI isn't set up in this build."
            )
        }

        val request = GeminiRequest(
            contents = listOf(GeminiContent(listOf(GeminiPart(prompt)))),
            tools = if (useSearch) listOf(GeminiTool()) else null
        )

        return try {
            var response = service.generate(MODEL, request)

            if (response.code() in RETRYABLE) {
                delay(RETRY_DELAY_MS)
                response = service.generate(MODEL, request)
            }
            if (response.code() in RETRYABLE && BACKUP_MODEL != MODEL) {
                response = service.generate(BACKUP_MODEL, request)
            }

            if (!response.isSuccessful) {
                Log.w(TAG, "AI request failed: ${response.code()}")
                return if (response.code() == 429) {
                    AIResult.Failure(AIFailure.RATE_LIMITED, "The AI limit has been reached for now. Try again later.")
                } else {
                    AIResult.Failure(AIFailure.UNAVAILABLE, "The AI is unavailable right now.")
                }
            }

            val candidate = response.body()?.candidates?.firstOrNull()
            val text = candidate?.content?.parts?.mapNotNull { it.text }?.joinToString("")?.trim().orEmpty()
            if (text.isBlank()) {
                AIResult.Failure(AIFailure.UNAVAILABLE, "The AI gave no answer.")
            } else {
                AIResult.Text(text, groundedBySearch = usedWebSearch(candidate?.groundingMetadata))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            Log.e(TAG, "AI network failure", e)
            AIResult.Failure(AIFailure.OFFLINE, "There was no connection for the AI.")
        } catch (e: Exception) {
            Log.e(TAG, "AI failure", e)
            AIResult.Failure(AIFailure.UNAVAILABLE, "The AI failed. Please try again.")
        }
    }

    private fun usedWebSearch(metadata: com.google.gson.JsonElement?): Boolean {
        if (metadata == null || !metadata.isJsonObject) return false
        val chunks = metadata.asJsonObject.getAsJsonArray("groundingChunks")
        return chunks != null && chunks.size() > 0
    }

    private companion object {
        const val TAG = "FreshTrackAI"
        val MODEL: String = BuildConfig.GEMINI_CHAT_MODEL
        const val BACKUP_MODEL = "gemini-3.5-flash-lite"
        val RETRYABLE = setOf(429, 500, 502, 503, 504)
        const val RETRY_DELAY_MS = 1500L
    }
}