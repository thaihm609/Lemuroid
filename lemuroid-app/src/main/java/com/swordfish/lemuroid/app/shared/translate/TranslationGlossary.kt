package com.swordfish.lemuroid.app.shared.translate

import android.content.Context
import com.swordfish.lemuroid.lib.preferences.SharedPreferencesHelper
import org.json.JSONArray
import org.json.JSONObject

data class GlossaryEntry(val source: String, val translation: String)

/**
 * The player's own corrections, kept in the shared (multi-process) preferences.
 * - glossary: a line that matches [source] exactly is shown as [translation] without asking the service;
 * - fixes: text the recognition misread ([source]) is replaced by the right text ([translation]) first.
 */
class TranslationGlossary(context: Context) {
    private val prefs = SharedPreferencesHelper.getSharedPreferences(context.applicationContext)

    fun entries(): List<GlossaryEntry> = read(KEY_GLOSSARY)

    fun fixes(): List<GlossaryEntry> = read(KEY_FIXES)

    /** The player's translation for this exact line, or null. */
    fun exact(text: String): String? {
        val key = normalize(text)
        return entries().firstOrNull { normalize(it.source) == key }?.translation
    }

    /** The corrected text when this line was misread before, otherwise [text] itself. */
    fun fix(text: String): String {
        val key = normalize(text)
        return fixes().firstOrNull { normalize(it.source) == key }?.translation ?: text
    }

    fun upsert(
        source: String,
        translation: String,
    ) = put(KEY_GLOSSARY, source, translation)

    fun addFix(
        wrong: String,
        right: String,
    ) {
        if (normalize(wrong) != normalize(right)) put(KEY_FIXES, wrong, right)
    }

    fun remove(entry: GlossaryEntry) = removeFrom(KEY_GLOSSARY, entry)

    fun removeFix(entry: GlossaryEntry) = removeFrom(KEY_FIXES, entry)

    fun update(
        old: GlossaryEntry,
        new: GlossaryEntry,
    ) {
        removeFrom(KEY_GLOSSARY, old)
        put(KEY_GLOSSARY, new.source, new.translation)
    }

    private fun put(
        key: String,
        source: String,
        translation: String,
    ) {
        val s = source.trim()
        val t = translation.trim()
        if (s.isEmpty() || t.isEmpty()) return
        val list = read(key).filterNot { normalize(it.source) == normalize(s) } + GlossaryEntry(s, t)
        write(key, list)
    }

    private fun removeFrom(
        key: String,
        entry: GlossaryEntry,
    ) = write(key, read(key).filterNot { normalize(it.source) == normalize(entry.source) })

    private fun read(key: String): List<GlossaryEntry> {
        val array = runCatching { JSONArray(prefs.getString(key, "[]")) }.getOrNull() ?: return emptyList()
        return (0 until array.length()).mapNotNull {
            val item = array.optJSONObject(it) ?: return@mapNotNull null
            GlossaryEntry(item.optString("s"), item.optString("t")).takeIf { e -> e.source.isNotEmpty() }
        }
    }

    private fun write(
        key: String,
        list: List<GlossaryEntry>,
    ) {
        val array = JSONArray()
        list.forEach { array.put(JSONObject().put("s", it.source).put("t", it.translation)) }
        prefs.edit().putString(key, array.toString()).apply()
    }

    companion object {
        private const val KEY_GLOSSARY = "translate_glossary"
        private const val KEY_FIXES = "translate_fixes"

        fun normalize(text: String) = text.trim().split(Regex("\\s+")).joinToString(" ").lowercase()
    }
}
