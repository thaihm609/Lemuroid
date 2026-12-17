package com.swordfish.lemuroid.app.shared.translate

import android.content.Context
import com.google.android.gms.tasks.Task
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import com.google.mlkit.nl.translate.Translation
import com.google.mlkit.nl.translate.Translator
import com.google.mlkit.nl.translate.TranslatorOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Translation on the device (ML Kit). Each language needs a model of about 30 MB, downloaded once
 * (network needed only for that); after that it works without a connection.
 */
object OfflineTranslator {
    private val translators = HashMap<String, Translator>()

    /** The recognizer script tells which language the game text is in. */
    fun sourceTag(script: OcrScript): String =
        when (script) {
            OcrScript.LATIN -> "en"
            OcrScript.JAPANESE -> "ja"
            OcrScript.CHINESE -> "zh"
            OcrScript.KOREAN -> "ko"
        }

    /** [onDownloading] is called before a model download starts, so the screen can say so. */
    suspend fun translate(
        context: Context,
        texts: List<String>,
        script: OcrScript,
        target: TranslationTarget,
        onDownloading: () -> Unit,
    ): List<String> {
        MlKitContext.initializeIfNeeded(context.applicationContext)
        val source = TranslateLanguage.fromLanguageTag(sourceTag(script))
        val destination = TranslateLanguage.fromLanguageTag(target.code.substringBefore('-'))
        if (source == null || destination == null) {
            throw TranslationException(TranslationException.Kind.SERVER, "Offline: unsupported language")
        }
        if (source == destination) return texts

        val translator =
            synchronized(translators) {
                translators.getOrPut("$source>$destination") {
                    Translation.getClient(
                        TranslatorOptions.Builder()
                            .setSourceLanguage(source)
                            .setTargetLanguage(destination)
                            .build(),
                    )
                }
            }

        val manager = RemoteModelManager.getInstance()
        val missing =
            listOf(source, destination).any {
                !manager.isModelDownloaded(TranslateRemoteModel.Builder(it).build()).await()
            }
        if (missing) onDownloading()
        try {
            translator.downloadModelIfNeeded(DownloadConditions.Builder().build()).await()
        } catch (e: Exception) {
            throw TranslationException(
                TranslationException.Kind.OFFLINE_MODEL,
                e.message ?: e.javaClass.simpleName,
            )
        }
        return texts.map { translator.translate(it).await() }
    }

    private suspend fun <T> Task<T>.await(): T =
        suspendCancellableCoroutine { continuation ->
            addOnSuccessListener { continuation.resume(it) }
            addOnFailureListener { continuation.resumeWithException(it) }
            addOnCanceledListener { continuation.cancel() }
        }
}
