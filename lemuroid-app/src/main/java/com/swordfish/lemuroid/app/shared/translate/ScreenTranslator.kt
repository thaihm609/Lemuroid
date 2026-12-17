package com.swordfish.lemuroid.app.shared.translate

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.annotation.StringRes
import com.swordfish.lemuroid.R
import com.swordfish.lemuroid.common.graphics.takeScreenshot
import com.swordfish.libretrodroid.GLRetroView
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import timber.log.Timber
import kotlin.math.abs

data class TranslatedItem(val original: String, val translated: String)

sealed interface TranslationUiState {
    data object Idle : TranslationUiState

    data class Working(@StringRes val message: Int) : TranslationUiState

    data class Result(val items: List<TranslatedItem>) : TranslationUiState

    data class Failed(val message: String) : TranslationUiState
}

/**
 * Captures the game frame, reads its text on the device and translates it online.
 *
 * - [translateOnce]: one shot, started by the translate button (phones).
 * - [runAuto]: keeps the translation up to date while it runs (TV): it waits for the picture to
 *   settle, then translates it only if it differs from the last translated picture.
 */
class ScreenTranslator(
    private val appContext: Context,
    private val scope: CoroutineScope,
) {
    private val preferences = TranslationPreferences(appContext)
    private val glossary = TranslationGlossary(appContext)

    private val mutableState = MutableStateFlow<TranslationUiState>(TranslationUiState.Idle)
    val state: StateFlow<TranslationUiState> = mutableState

    private var job: Job? = null

    private val cache =
        object : LinkedHashMap<String, String>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, String>?) = size > CACHE_SIZE
        }

    fun translateOnce(view: GLRetroView) {
        job?.cancel()
        job =
            scope.launch {
                translateFrame(view, showProgress = true)
            }
    }

    /** Translates one line again (the player corrected the original text). */
    suspend fun retranslate(text: String): String {
        val fixed = glossary.fix(text)
        glossary.exact(fixed)?.let { return it }
        val apiKey = preferences.apiKey
        return TextTranslator.translate(
            listOf(fixed),
            preferences.provider,
            preferences.target,
            apiKey,
            preferences.geminiModel,
            glossary.entries(),
            offline = offlineTranslation(preferences.script, preferences.target),
        ).first()
    }

    private fun offlineTranslation(
        script: OcrScript,
        target: TranslationTarget,
    ): suspend (List<String>) -> List<String> =
        { texts ->
            OfflineTranslator.translate(appContext, texts, script, target) {
                // Always shown: on TV this is the only sign that the language pack is downloading.
                mutableState.value = TranslationUiState.Working(R.string.translate_downloading_model)
            }
        }

    /** The player corrected a line: [original] may have been misread, [translated] may be reworded. */
    fun correct(
        item: TranslatedItem,
        original: String,
        translated: String,
        pinTranslation: Boolean,
    ) {
        val newOriginal = original.trim()
        val newTranslated = translated.trim()
        val current = mutableState.value as? TranslationUiState.Result ?: return
        if (newOriginal.isEmpty() || newTranslated.isEmpty()) return
        glossary.addFix(item.original, newOriginal)
        if (pinTranslation) glossary.upsert(newOriginal, newTranslated)
        mutableState.value =
            TranslationUiState.Result(
                current.items.map { if (it == item) TranslatedItem(newOriginal, newTranslated) else it },
            )
    }

    fun dismiss() {
        job?.cancel()
        job = null
        mutableState.value = TranslationUiState.Idle
    }

    /** Runs until the calling coroutine is cancelled. */
    suspend fun runAuto(viewProvider: () -> GLRetroView?) {
        var previous: IntArray? = null
        var translated: IntArray? = null
        try {
            while (true) {
                delay(AUTO_INTERVAL_MS)
                val view = viewProvider() ?: continue
                val signature =
                    runCatching { view.takeScreenshot(SIGNATURE_RESOLUTION, 1)?.let(::signature) }
                        .getOrNull() ?: continue

                val stable = previous != null && changedFraction(previous, signature) < STABLE_THRESHOLD
                previous = signature
                if (!stable) continue

                val alreadyTranslated = translated != null && changedFraction(translated, signature) < CHANGE_THRESHOLD
                if (alreadyTranslated) continue

                translated = signature
                translateFrame(view, showProgress = false)
            }
        } finally {
            mutableState.value = TranslationUiState.Idle
        }
    }

    private suspend fun translateFrame(
        view: GLRetroView,
        showProgress: Boolean,
    ) {
        try {
            val apiKey = preferences.apiKey
            val provider = preferences.provider
            if (apiKey.isBlank() && provider != TranslationProvider.OFFLINE) {
                throw TranslationException(TranslationException.Kind.MISSING_KEY)
            }
            val target = preferences.target

            if (showProgress) mutableState.value = TranslationUiState.Working(R.string.translate_reading_text)
            val bitmap =
                view.takeScreenshot(OCR_RESOLUTION, 2)
                    ?: throw TranslationException(TranslationException.Kind.NO_IMAGE)
            if (provider == TranslationProvider.GEMINI && preferences.aiVision) {
                if (showProgress) mutableState.value = TranslationUiState.Working(R.string.translate_ai_reading)
                val items =
                    GeminiTranslator.translateImage(bitmap, target, apiKey, preferences.geminiModel, glossary.entries())
                mutableState.value =
                    TranslationUiState.Result(
                        items.map {
                            val original = glossary.fix(it.original)
                            TranslatedItem(original, glossary.exact(original) ?: it.translated)
                        },
                    )
                return
            }
            val paragraphs =
                ScreenOcr.recognize(appContext, bitmap, preferences.script).map { glossary.fix(it) }.distinct()
            if (paragraphs.isEmpty()) throw TranslationException(TranslationException.Kind.NO_TEXT)

            if (showProgress) mutableState.value = TranslationUiState.Working(R.string.translate_translating)
            fun cacheKey(text: String) = "${provider.id}|${target.code}|$text"

            val missing =
                paragraphs.filter { glossary.exact(it) == null && synchronized(cache) { cache[cacheKey(it)] } == null }
            if (missing.isNotEmpty()) {
                val results =
                    TextTranslator.translate(
                        missing,
                        provider,
                        target,
                        apiKey,
                        preferences.geminiModel,
                        glossary.entries(),
                        offline = offlineTranslation(preferences.script, target),
                    )
                synchronized(cache) {
                    missing.zip(results).forEach { (text, translated) -> cache[cacheKey(text)] = translated }
                }
            }

            val items =
                paragraphs.map { text ->
                    TranslatedItem(text, glossary.exact(text) ?: synchronized(cache) { cache[cacheKey(text)] } ?: text)
                }
            mutableState.value = TranslationUiState.Result(items)
        } catch (e: CancellationException) {
            throw e
        } catch (e: TranslationException) {
            handleError(e, showProgress)
        } catch (e: Throwable) {
            Timber.e(e, "Screen translation failed")
            mutableState.value =
                TranslationUiState.Failed(
                    appContext.getString(R.string.translate_error_generic, e.message ?: e.javaClass.simpleName),
                )
        }
    }

    private fun handleError(
        error: TranslationException,
        showProgress: Boolean,
    ) {
        // In automatic mode a picture without text just hides the translation.
        if (!showProgress && error.kind == TranslationException.Kind.NO_TEXT) {
            mutableState.value = TranslationUiState.Idle
            return
        }
        val message =
            when (error.kind) {
                TranslationException.Kind.MISSING_KEY -> appContext.getString(R.string.translate_error_missing_key)
                TranslationException.Kind.NO_IMAGE -> appContext.getString(R.string.translate_error_no_image)
                TranslationException.Kind.NO_TEXT -> appContext.getString(R.string.translate_error_no_text)
                TranslationException.Kind.BAD_RESPONSE -> appContext.getString(R.string.translate_error_bad_response)
                TranslationException.Kind.OFFLINE_MODEL ->
                    appContext.getString(R.string.translate_error_offline_model, error.message.orEmpty())
                TranslationException.Kind.SERVER ->
                    appContext.getString(R.string.translate_error_generic, error.message.orEmpty())
            }
        mutableState.value = TranslationUiState.Failed(message)
    }

    /** Coarse luminance grid of the frame, used to tell whether the picture changed. */
    private fun signature(bitmap: Bitmap): IntArray {
        val small = Bitmap.createScaledBitmap(bitmap, GRID_WIDTH, GRID_HEIGHT, true)
        val pixels = IntArray(GRID_WIDTH * GRID_HEIGHT)
        small.getPixels(pixels, 0, GRID_WIDTH, 0, 0, GRID_WIDTH, GRID_HEIGHT)
        return IntArray(pixels.size) {
            val p = pixels[it]
            (Color.red(p) * 3 + Color.green(p) * 6 + Color.blue(p)) / 10
        }
    }

    private fun changedFraction(
        first: IntArray,
        second: IntArray,
    ): Float {
        if (first.size != second.size) return 1f
        var changed = 0
        for (i in first.indices) {
            if (abs(first[i] - second[i]) > CELL_THRESHOLD) changed++
        }
        return changed.toFloat() / first.size
    }

    companion object {
        private const val OCR_RESOLUTION = 1280
        private const val SIGNATURE_RESOLUTION = 192
        private const val GRID_WIDTH = 96
        private const val GRID_HEIGHT = 54
        private const val CELL_THRESHOLD = 24
        private const val STABLE_THRESHOLD = 0.003f
        private const val CHANGE_THRESHOLD = 0.006f
        private const val AUTO_INTERVAL_MS = 1500L
        private const val CACHE_SIZE = 200
    }
}
