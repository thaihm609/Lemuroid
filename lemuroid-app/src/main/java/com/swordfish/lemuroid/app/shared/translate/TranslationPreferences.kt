package com.swordfish.lemuroid.app.shared.translate

import android.content.Context
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper

enum class TranslationProvider(val id: String) {
    GOOGLE("google"),
    DEEPL("deepl"),
    GEMINI("gemini"),
    OFFLINE("offline"),
    ;

    companion object {
        fun fromId(id: String?) = values().firstOrNull { it.id == id } ?: GOOGLE
    }
}

/** Language the text is written in. It only selects the on-device recognizer. */
enum class OcrScript(val id: String) {
    LATIN("latin"),
    JAPANESE("japanese"),
    CHINESE("chinese"),
    KOREAN("korean"),
    ;

    companion object {
        fun fromId(id: String?) = values().firstOrNull { it.id == id } ?: LATIN
    }
}

/** Target language: Google code (the one stored in settings) and the matching DeepL code. */
data class TranslationTarget(val code: String, val deepL: String) {
    companion object {
        private val ALL =
            listOf(
                TranslationTarget("vi", "VI"),
                TranslationTarget("en", "EN-US"),
                TranslationTarget("ja", "JA"),
                TranslationTarget("zh-CN", "ZH-HANS"),
                TranslationTarget("zh-TW", "ZH-HANT"),
                TranslationTarget("ko", "KO"),
                TranslationTarget("fr", "FR"),
                TranslationTarget("de", "DE"),
                TranslationTarget("es", "ES"),
                TranslationTarget("it", "IT"),
                TranslationTarget("pt", "PT-BR"),
                TranslationTarget("ru", "RU"),
                TranslationTarget("th", "TH"),
                TranslationTarget("id", "ID"),
            )

        fun fromCode(code: String?) = ALL.firstOrNull { it.code == code } ?: ALL.first()
    }
}

/** Snapshot of the translation settings, read from the shared (multi-process) preferences. */
class TranslationPreferences(private val context: Context) {
    private val prefs get() = SharedPreferencesHelper.getSharedPreferences(context)

    private fun key(id: Int) = context.getString(id)

    val provider: TranslationProvider
        get() = TranslationProvider.fromId(prefs.getString(key(R.string.pref_key_translate_provider), null))

    val apiKey: String
        get() = prefs.getString(key(R.string.pref_key_translate_api_key), "").orEmpty().trim()

    val geminiModel: String
        get() = GeminiTranslator.effectiveModel(prefs.getString(key(R.string.pref_key_translate_gemini_model), null))

    /** Gemini reads the screenshot itself instead of using on-device text recognition. */
    val aiVision: Boolean
        get() = prefs.getBoolean(key(R.string.pref_key_translate_ai_vision), true)

    val target: TranslationTarget
        get() = TranslationTarget.fromCode(prefs.getString(key(R.string.pref_key_translate_target), null))

    val script: OcrScript
        get() = OcrScript.fromId(prefs.getString(key(R.string.pref_key_translate_source), null))
}
