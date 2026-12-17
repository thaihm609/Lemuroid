package com.swordfish.lemuroid.app.shared.translate

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * Translation by Google Gemini. It can read the screenshot itself and writes natural game dialogue
 * instead of a word-for-word translation.
 */
object GeminiTranslator {
    const val DEFAULT_MODEL = "gemini-3.5-flash-lite"

    // Models Google no longer offers to new users fall back to the default.
    private val RETIRED_MODELS = setOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-1.5-flash")

    private val JSON = "application/json; charset=utf-8".toMediaType()

    private val client by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    fun effectiveModel(saved: String?): String {
        val model = saved.orEmpty().trim()
        return if (model.isEmpty() || model in RETIRED_MODELS) DEFAULT_MODEL else model
    }

    /** The model reads the screenshot itself. Returns (original, translated) pairs in reading order. */
    suspend fun translateImage(
        bitmap: Bitmap,
        target: TranslationTarget,
        apiKey: String,
        model: String,
        glossary: List<GlossaryEntry> = emptyList(),
    ): List<TranslatedItem> {
        if (apiKey.isBlank()) throw TranslationException(TranslationException.Kind.MISSING_KEY)
        return withContext(Dispatchers.IO) {
            val reply = send(apiKey, model, systemPrompt(target, glossary), IMAGE_PROMPT, png(bitmap))
            val array = parse(reply) as? JSONArray ?: throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
            val items =
                (0 until array.length()).mapNotNull { index ->
                    val item = array.optJSONObject(index) ?: return@mapNotNull null
                    val original = item.optString("original").trim()
                    val translated = item.optString("translated").trim()
                    if (translated.isEmpty()) null else TranslatedItem(original, translated)
                }
            if (items.isEmpty()) throw TranslationException(TranslationException.Kind.NO_TEXT)
            items
        }
    }

    /** Text already recognized on the device. */
    suspend fun translateTexts(
        texts: List<String>,
        target: TranslationTarget,
        apiKey: String,
        model: String,
        glossary: List<GlossaryEntry> = emptyList(),
    ): List<String> {
        if (apiKey.isBlank()) throw TranslationException(TranslationException.Kind.MISSING_KEY)
        if (texts.isEmpty()) return emptyList()
        return withContext(Dispatchers.IO) {
            val prompt =
                "Translate each string of this JSON array. They are lines of one game screen, in reading order, " +
                    "and may contain recognition mistakes: fix obvious ones using the context. " +
                    "Reply with only a JSON array of strings with exactly ${texts.size} items, in the same order.\n\n" +
                    JSONArray(texts).toString()
            val reply = send(apiKey, model, systemPrompt(target, glossary), prompt, null)
            val array = parse(reply) as? JSONArray ?: throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
            if (array.length() != texts.size) throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
            (0 until array.length()).map { array.optString(it) }
        }
    }

    private fun systemPrompt(
        target: TranslationTarget,
        glossary: List<GlossaryEntry>,
    ): String =
        "You are a professional video game localizer. Translate game text into language code ${target.code}. " +
            "Write natural, fluent text a native player would enjoy: keep each character's tone and personality, " +
            "keep jokes and exclamations lively, and keep menu and item labels short. " +
            "Keep character names and place names unchanged. " +
            "Keep control codes, placeholders and numbers (%s, {0}, <name>, \\n) exactly as they are. " +
            "Never explain anything and never add text that is not in the game." +
            if (glossary.isEmpty()) {
                ""
            } else {
                "\n\nGlossary written by the player. Always use these translations:\n" +
                    glossary.take(80).joinToString("\n") { "- ${it.source} => ${it.translation}" }
            }

    private fun send(
        apiKey: String,
        model: String,
        system: String,
        prompt: String,
        png: ByteArray?,
    ): String {
        val parts = JSONArray().put(JSONObject().put("text", prompt))
        if (png != null) {
            parts.put(
                JSONObject().put(
                    "inline_data",
                    JSONObject()
                        .put("mime_type", "image/png")
                        .put("data", Base64.encodeToString(png, Base64.NO_WRAP)),
                ),
            )
        }
        val body =
            JSONObject()
                .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
                .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                .put(
                    "generationConfig",
                    JSONObject().put("temperature", 0.4).put("responseMimeType", "application/json"),
                )
                .toString()
                .toRequestBody(JSON)

        val request =
            Request.Builder()
                .url("https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent")
                .header("x-goog-api-key", apiKey)
                .post(body)
                .build()
        client.newCall(request).execute().use { response ->
            val json =
                try {
                    JSONObject(response.body?.string().orEmpty())
                } catch (e: Exception) {
                    throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
                }
            if (!response.isSuccessful) {
                val message =
                    json.optJSONObject("error")?.optString("message").orEmpty().ifBlank { "HTTP ${response.code}" }
                throw TranslationException(TranslationException.Kind.SERVER, "Gemini: $message")
            }
            val partsOut =
                json.optJSONArray("candidates")?.optJSONObject(0)
                    ?.optJSONObject("content")?.optJSONArray("parts")
                    ?: throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
            val text =
                (0 until partsOut.length()).joinToString("") { partsOut.optJSONObject(it)?.optString("text").orEmpty() }
            if (text.isBlank()) throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
            return text
        }
    }

    /** The model is asked for JSON only, but may still wrap it in a code fence. */
    private fun parse(reply: String): Any {
        var text = reply.trim()
        if (text.startsWith("```")) {
            text = text.replace(Regex("^```[a-zA-Z]*\\s*"), "").replace(Regex("\\s*```$"), "")
        }
        val start = text.indexOf('[')
        val end = text.lastIndexOf(']')
        if (start in 0 until end) text = text.substring(start, end + 1)
        return try {
            JSONArray(text)
        } catch (e: Exception) {
            throw TranslationException(TranslationException.Kind.BAD_RESPONSE)
        }
    }

    private fun png(bitmap: Bitmap): ByteArray {
        val output = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)
        return output.toByteArray()
    }

    private const val IMAGE_PROMPT =
        "This is a screenshot of a game. Read all the text the player is meant to read (dialogue, " +
            "menus, items, tutorials) in natural reading order. Join the lines of one dialogue box into one " +
            "item and skip scores, HUD numbers and decorative text. Translate each item. " +
            "Reply with only a JSON array: [{\"original\": \"...\", \"translated\": \"...\"}]."
}
