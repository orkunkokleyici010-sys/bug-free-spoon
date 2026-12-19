package com.goalanthem

import android.graphics.Bitmap

/** Keeps a small full-screen preview and the latest OCR / visual-analysis details. */
object DebugInfo {
    @Volatile var lastCrop: Bitmap? = null
    @Volatile var lastRawText: String = "Henüz okuma yok"
    @Volatile var lastParsed: String = "-"
    @Volatile var lastStatus: String = "-"
    @Volatile var lastFrameInsight: String = "Tam ekran görüntüsü bekleniyor"
    @Volatile var lastUpdateMillis: Long = 0L

    private var displayedPreview: Bitmap? = null

    @Synchronized
    fun update(crop: Bitmap?, raw: String, parsed: String, frameInsight: String = "-") {
        if (crop != null && !crop.isRecycled) {
            val replacement = crop.copy(Bitmap.Config.ARGB_8888, false)
            val previous = lastCrop
            lastCrop = replacement
            if (previous != null && previous !== displayedPreview &&
                previous !== replacement && !previous.isRecycled
            ) {
                previous.recycle()
            }
        }
        lastRawText = raw
        lastParsed = parsed
        lastFrameInsight = frameInsight
        lastUpdateMillis = System.currentTimeMillis()
    }

    /** Called on the UI thread after ImageView receives the new bitmap. */
    @Synchronized
    fun markDisplayed(bitmap: Bitmap) {
        val previous = displayedPreview
        displayedPreview = bitmap
        if (previous != null && previous !== bitmap && previous !== lastCrop && !previous.isRecycled) {
            previous.recycle()
        }
    }
}
