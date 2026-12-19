package com.goalanthem

import android.content.Context
import android.graphics.Bitmap
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions

/**
 * OCR for the eFootball scoreboard (upper-left HUD). The crop size is adjustable
 * from the app (Settings) because HUD layouts differ between devices and modes.
 */
class ScoreboardOcr(private val context: Context) {
    private val recognizer = TextRecognition.getClient(
        TextRecognizerOptions.DEFAULT_OPTIONS
    )

    fun analyze(screenBitmap: Bitmap, callback: (ScoreboardReading) -> Unit) {
        if (screenBitmap.width <= screenBitmap.height) {
            DebugInfo.update(null, "Yatay ekran algılanmadı", "-")
            callback(ScoreboardReading(null, null, "Landscape scoreboard not detected"))
            return
        }

        val cropWidth = (screenBitmap.width * Settings.cropWidthPct(context) / 100f)
            .toInt().coerceIn(1, screenBitmap.width)
        val cropHeight = (screenBitmap.height * Settings.cropHeightPct(context) / 100f)
            .toInt().coerceIn(1, screenBitmap.height)
        val raw = Bitmap.createBitmap(screenBitmap, 0, 0, cropWidth, cropHeight)

        // Small HUD text reads far better when upscaled.
        val scale = if (cropWidth < 1400) 2 else 1
        val crop = if (scale > 1) {
            Bitmap.createScaledBitmap(raw, cropWidth * scale, cropHeight * scale, true)
                .also { raw.recycle() }
        } else {
            raw
        }

        val image = InputImage.fromBitmap(crop, 0)
        recognizer.process(image)
            .addOnSuccessListener { result ->
                val tokens = result.textBlocks
                    .flatMap { it.lines }
                    .flatMap { it.elements }
                    .mapNotNull { element ->
                        val b = element.boundingBox ?: return@mapNotNull null
                        OcrToken(element.text.trim(), b.left, b.top, b.right, b.bottom)
                    }
                val reading = ScoreboardParser.parse(tokens, crop.width, crop.height, result.text)
                DebugInfo.update(
                    crop,
                    result.text.replace('\n', ' | ').ifBlank { "(metin yok)" },
                    "taraf=${reading.ourSide ?: "?"}  skor=" +
                        (reading.score?.let { "${it.leftGoals}-${it.rightGoals}" } ?: "?")
                )
                callback(reading)
            }
            .addOnFailureListener {
                DebugInfo.update(crop, "OCR hatası: ${it.message}", "-")
                callback(ScoreboardReading(null, null, "OCR error: ${it.message ?: "unknown"}"))
            }
            .addOnCompleteListener {
                crop.recycle()
            }
    }

    fun close() {
        recognizer.close()
    }
}
