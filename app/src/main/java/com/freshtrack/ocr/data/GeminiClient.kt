package com.freshtrack.ocr.data

import com.freshtrack.ocr.BuildConfig
import com.freshtrack.ocr.auth.SupabaseClientProvider
import io.github.jan.supabase.auth.auth
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import retrofit2.http.Body
import retrofit2.http.POST
import retrofit2.http.Path
import java.util.concurrent.TimeUnit

interface GeminiService {

    @POST("v1beta/models/{model}:generateContent")
    suspend fun generate(
        @Path("model") model: String,
        @Body request: GeminiRequest
    ): retrofit2.Response<GeminiResponse>

    // Used to read a printed date from a photo when on-device OCR fails.
    @POST("v1beta/models/{model}:generateContent")
    suspend fun vision(
        @Path("model") model: String,
        @Body request: VisionRequest
    ): retrofit2.Response<GeminiResponse>

    // Used by the chatbot (system prompt + multi-turn history).
    @POST("v1beta/models/{model}:generateContent")
    suspend fun chat(
        @Path("model") model: String,
        @Body request: ChatRequest
    ): retrofit2.Response<GeminiResponse>
}

/** Direct mode: the app holds the Gemini key (development only). */
private class ApiKeyInterceptor(
    private val apiKey: String
) : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
            .newBuilder()
            .header("x-goog-api-key", apiKey)
            .build()

        return chain.proceed(request)
    }
}

/** Proxy mode: the signed-in user's Supabase token; the Gemini key stays on the server. */
private class UserTokenInterceptor : Interceptor {

    override fun intercept(chain: Interceptor.Chain): Response {
        val token = SupabaseClientProvider.client.auth.currentSessionOrNull()?.accessToken

        val request = chain.request().newBuilder()
            .header("apikey", BuildConfig.SUPABASE_PUBLISHABLE_KEY)
            .apply { if (token != null) header("Authorization", "Bearer $token") }
            .build()

        return chain.proceed(request)
    }
}

/**
 * Every AI call in the app goes through here.
 *
 * - GEMINI_USE_PROXY=true (local.properties): calls go to the Supabase Edge Function
 *   "gemini-proxy". No Gemini key is needed in the app; the user must be logged in.
 * - otherwise: calls go straight to Google with GEMINI_API_KEY (old behaviour).
 */
object GeminiClient {

    private val useProxy: Boolean
        get() = BuildConfig.GEMINI_USE_PROXY && BuildConfig.SUPABASE_URL.isNotBlank()

    /** Not blank when AI calls can be made. Screens use it for their "AI not set up" check. */
    val credential: String
        get() = if (useProxy) "via-supabase-proxy" else BuildConfig.GEMINI_API_KEY

    private val okHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .addInterceptor(if (useProxy) UserTokenInterceptor() else ApiKeyInterceptor(BuildConfig.GEMINI_API_KEY))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val baseUrl: String
        get() = if (useProxy) {
            BuildConfig.SUPABASE_URL.trimEnd('/') + "/functions/v1/gemini-proxy/"
        } else {
            "https://generativelanguage.googleapis.com/"
        }

    val service: GeminiService by lazy {
        Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(okHttpClient)
            .addConverterFactory(GsonConverterFactory.create())
            .build()
            .create(GeminiService::class.java)
    }
}