package com.goalanthem

import android.graphics.Bitmap

/**
 * Keeps the last game frame the OCR looked at, so the main screen can show
 * exactly what the app "sees". Only touched from the main thread (ML Kit callbacks).
 */
object DebugInfo {
    @Volatile var lastCrop: Bitmap? = null
    @Volatile var lastRawText: String = "Henüz okuma yok"
    @Volatile var lastParsed: String = "-"
    @Volatile var lastStatus: String = "-"
    @Volatile var lastUpdateMillis: Long = 0L

    fun update(crop: Bitmap?, raw: String, parsed: String) {
        if (crop != null && !crop.isRecycled) {
            lastCrop = crop.copy(Bitmap.Config.ARGB_8888, false)
        }
        lastRawText = raw
        lastParsed = parsed
        lastUpdateMillis = System.currentTimeMillis()
    }
}
