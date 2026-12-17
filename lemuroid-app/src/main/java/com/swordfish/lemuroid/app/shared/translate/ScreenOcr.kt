package com.swordfish.lemuroid.app.shared.translate

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.common.sdkinternal.MlKitContext
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.japanese.JapaneseTextRecognizerOptions
import com.google.mlkit.vision.text.korean.KoreanTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Reads the text of a game frame on the device with ML Kit. */
object ScreenOcr {
    private val recognizers = mutableMapOf<OcrScript, TextRecognizer>()

    @Synchronized
    private fun recognizer(script: OcrScript): TextRecognizer =
        recognizers.getOrPut(script) {
            when (script) {
                OcrScript.LATIN -> TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
                OcrScript.JAPANESE -> TextRecognition.getClient(JapaneseTextRecognizerOptions.Builder().build())
                OcrScript.CHINESE -> TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
                OcrScript.KOREAN -> TextRecognition.getClient(KoreanTextRecognizerOptions.Builder().build())
            }
        }

    /** Returns the text blocks of the picture (a dialog or a menu entry each), top to bottom. */
    suspend fun recognize(
        context: Context,
        bitmap: Bitmap,
        script: OcrScript,
    ): List<String> =
        suspendCancellableCoroutine { continuation ->
            // The game runs in its own process: make sure ML Kit is initialized there.
            MlKitContext.initializeIfNeeded(context.applicationContext)
            recognizer(script)
                .process(InputImage.fromBitmap(bitmap, 0))
                .addOnSuccessListener { result ->
                    val separator = if (script == OcrScript.LATIN) " " else ""
                    val blocks =
                        result.textBlocks
                            .sortedBy { it.boundingBox?.top ?: 0 }
                            .map { block -> block.lines.joinToString(separator) { it.text }.trim() }
                            // Drop scores, timers and other blocks without a single letter.
                            .filter { text -> text.any { it.isLetter() } }
                    continuation.resume(blocks)
                }
                .addOnFailureListener { continuation.resumeWithException(it) }
        }
}
