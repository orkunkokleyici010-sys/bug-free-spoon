package com.goalanthem

import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * Slower scoreboard-only validation path. The service runs full-screen visual
 * sampling independently and calls this only a few times per second.
 */
class ScoreboardOcr {
    private val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)

    fun analyze(
        screenBitmap: Bitmap,
        expectedAnchor: ScoreboardAnchor? = null,
        callback: (ScoreboardReading) -> Unit
    ) {
        if (screenBitmap.width <= screenBitmap.height) {
            DebugInfo.update(null, "Yatay ekran algılanmadı", "-")
            callback(ScoreboardReading(null, null, "Landscape screen not detected"))
            return
        }

        val ocrWidth = minOf(screenBitmap.width, MAX_OCR_WIDTH)
        val ocrHeight = (screenBitmap.height * (ocrWidth.toFloat() / screenBitmap.width))
            .toInt().coerceAtLeast(1)
        val ocrBitmap = if (ocrWidth != screenBitmap.width) {
            Bitmap.createScaledBitmap(screenBitmap, ocrWidth, ocrHeight, true)
        } else {
            screenBitmap
        }

        recognizer.process(InputImage.fromBitmap(ocrBitmap, 0))
            .addOnSuccessListener { result ->
                val tokens = result.textBlocks
                    .flatMap { it.lines }
                    .flatMap { it.elements }
                    .mapNotNull { element ->
                        val bounds = element.boundingBox ?: return@mapNotNull null
                        OcrToken(element.text.trim(), bounds.left, bounds.top, bounds.right, bounds.bottom)
                    }

                val reading = ScoreboardParser.parse(
                    tokens, ocrBitmap.width, ocrBitmap.height, result.text, expectedAnchor
                )
                val previewWidth = minOf(screenBitmap.width, DEBUG_PREVIEW_WIDTH)
                val previewHeight = (screenBitmap.height *
                    (previewWidth.toFloat() / screenBitmap.width)).toInt().coerceAtLeast(1)
                val preview = Bitmap.createScaledBitmap(
                    screenBitmap, previewWidth, previewHeight, true
                )
                DebugInfo.update(
                    preview,
                    result.text.replace("\n", " | ").ifBlank { "(metin yok)" },
                    "taraf=" + (reading.ourSide ?: "?") + "  skor=" +
                        (reading.score?.let { it.leftGoals.toString() + "-" + it.rightGoals } ?: "?")
                )
                if (!preview.isRecycled) preview.recycle()
                callback(reading)
            }
            .addOnFailureListener { error ->
                DebugInfo.update(null, "OCR hatası: " + (error.message ?: "bilinmeyen hata"), "-")
                callback(ScoreboardReading(null, null, "OCR error"))
            }
            .addOnCompleteListener {
                if (ocrBitmap !== screenBitmap && !ocrBitmap.isRecycled) ocrBitmap.recycle()
            }
    }

    fun close() {
        recognizer.close()
    }

    companion object {
        private const val MAX_OCR_WIDTH = 1920
        private const val DEBUG_PREVIEW_WIDTH = 640
    }
}
