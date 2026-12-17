package com.swordfish.lemuroid.app.shared.translate

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class TranslationException(
    val kind: Kind,
    detail: String? = null,
) : Exception(detail) {
    enum class Kind { MISSING_KEY, NO_IMAGE, NO_TEXT, BAD_RESPONSE, SERVER, OFFLINE_MODEL }
}

/** Online translation through Google Cloud Translation (v2) or DeepL. */
object TextTranslator {
    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()
    }

    /** Result has the same size and order as [texts]. */
    suspend fun translate(
        texts: List<String>,
        provider: TranslationProvider,
        target: TranslationTarget,
        apiKey: String,
        geminiModel: String = GeminiTranslator.DEFAULT_MODEL,
        glossary: List<GlossaryEntry> = emptyList(),
        offline: (suspend (List<String>) -> List<String>)? = null,
    ): List<String> {
        if (provider == TranslationProvider.OFFLINE) {
            return offline?.invoke(texts) ?: throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
        }
        if (apiKey.isBlank()) throw TranslationException(TranslationException.Kind.MISSING_KEY)
        if (texts.isEmpty()) return emptyList()
        if (provider == TranslationProvider.GEMINI) {
            return GeminiTranslator.translateTexts(texts, target, apiKey, geminiModel, glossary)
        }
        return withContext(Dispatchers.IO) {
            when (provider) {
                TranslationProvider.GOOGLE -> google(texts, target, apiKey)
                TranslationProvider.DEEPL -> deepL(texts, target, apiKey)
                TranslationProvider.GEMINI, TranslationProvider.OFFLINE -> emptyList()
            }
        }
    }

    private fun google(
        texts: List<String>,
        target: TranslationTarget,
        apiKey: String,
    ): List<String> {
        val url =
            okhttp3.HttpUrl.Builder()
                .scheme("https")
                .host("translation.googleapis.com")
                .addPathSegments("language/translate/v2")
                .addQueryParameter("key", apiKey)
                .build()
        val body =
            JSONObject()
                .put("q", JSONArray(texts))
                .put("target", target.code)
                .put("format", "text")
                .toString()
                .toRequestBody(JSON)

        val request = Request.Builder().url(url).post(body).build()
        client.newCall(request).execute().use { response ->
            val json = parse(response.body?.string())
            json.optJSONObject("error")?.let {
                throw TranslationException(TranslationException.Kind.SERVER, "Google: " + it.optString("message"))
            }
            val items =
                json.optJSONObject("data")?.optJSONArray("translations")
                    ?: throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
            return collect(items, "translatedText", texts.size)
        }
    }

    // DeepL free keys end in ":fx" and use another host.
    private fun deepL(
        texts: List<String>,
        target: TranslationTarget,
        apiKey: String,
    ): List<String> {
        val host = if (apiKey.endsWith(":fx")) "api-free.deepl.com" else "api.deepl.com"
        val body =
            JSONObject()
                .put("text", JSONArray(texts))
                .put("target_lang", target.deepL)
                .toString()
                .toRequestBody(JSON)

        val request =
            Request.Builder()
                .url("https://$host/v2/translate")
                .header("Authorization", "DeepL-Auth-Key $apiKey")
                .post(body)
                .build()
        client.newCall(request).execute().use { response ->
            val json = parse(response.body?.string())
            if (!response.isSuccessful) {
                val message = json.optString("message").ifBlank { "HTTP ${response.code}" }
                throw TranslationException(TranslationException.Kind.SERVER, "DeepL: $message")
            }
            val items =
                json.optJSONArray("translations")
                    ?: throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
            return collect(items, "text", texts.size)
        }
    }

    private fun parse(text: String?): JSONObject {
        return try {
            JSONObject(text ?: "")
        } catch (e: Exception) {
            throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
        }
    }

    private fun collect(
        items: JSONArray,
        field: String,
        expected: Int,
    ): List<String> {
        if (items.length() != expected) throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
        return (0 until items.length()).map { items.getJSONObject(it).optString(field) }
    }
}
