package com.goalanthem

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.abs

/** Lightweight whole-screen visual context. It detects scene changes, not goals. */
data class FrameInsight(
    val changedPercent: Int,
    val averageDifference: Int,
    val sceneTransition: Boolean
) {
    fun summary(): String {
        val state = if (sceneTransition) "belirgin sahne/kamera değişimi" else "normal oyun akışı"
        return "Tam ekran analizi: görsel değişim %" + changedPercent + " • " + state
    }
}

/**
 * Samples the complete frame at very low resolution to follow broad motion
 * and camera transitions without expensive full-resolution image processing.
 * Score changes remain the only signal that can trigger the anthem.
 */
class GameFrameAnalyzer {
    private var previousLuma: IntArray? = null

    @Synchronized
    fun analyze(frame: Bitmap): FrameInsight {
        val sample = if (frame.width == SAMPLE_WIDTH && frame.height == SAMPLE_HEIGHT) {
            frame
        } else {
            Bitmap.createScaledBitmap(frame, SAMPLE_WIDTH, SAMPLE_HEIGHT, false)
        }

        val pixels = IntArray(SAMPLE_WIDTH * SAMPLE_HEIGHT)
        sample.getPixels(pixels, 0, SAMPLE_WIDTH, 0, 0, SAMPLE_WIDTH, SAMPLE_HEIGHT)
        if (sample !== frame) sample.recycle()

        val current = IntArray(pixels.size) { index ->
            val color = pixels[index]
            (Color.red(color) * 299 + Color.green(color) * 587 + Color.blue(color) * 114) / 1000
        }

        val old = previousLuma
        previousLuma = current
        if (old == null || old.size != current.size) return FrameInsight(0, 0, false)

        var changed = 0
        var differenceSum = 0
        for (i in current.indices) {
            val difference = abs(current[i] - old[i])
            differenceSum += difference
            if (difference >= PIXEL_CHANGE_THRESHOLD) changed++
        }

        val changedPercent = changed * 100 / current.size
        val averageDifference = differenceSum / current.size
        val sceneTransition = changedPercent >= SCENE_CHANGE_PERCENT &&
            averageDifference >= SCENE_CHANGE_DIFFERENCE
        return FrameInsight(changedPercent, averageDifference, sceneTransition)
    }

    @Synchronized
    fun reset() {
        previousLuma = null
    }

    companion object {
        private const val SAMPLE_WIDTH = 96
        private const val SAMPLE_HEIGHT = 54
        private const val PIXEL_CHANGE_THRESHOLD = 28
        private const val SCENE_CHANGE_PERCENT = 52
        private const val SCENE_CHANGE_DIFFERENCE = 34
    }
}
