package com.goalanthem

import android.graphics.Bitmap

/** Keeps the last sampled full-screen preview and live diagnostics. */
object DebugInfo {
    @Volatile var lastCrop: Bitmap? = null
    @Volatile var lastRawText: String = "Henüz okuma yok"
    @Volatile var lastParsed: String = "-"
    @Volatile var lastStatus: String = "-"
    @Volatile var lastFrameInsight: String = "Canlı analiz bekleniyor"
    @Volatile var lastGoalInfo: String = "Henüz gol olayı yok"
    @Volatile var lastUpdateMillis: Long = 0L

    private var displayedPreview: Bitmap? = null
    private var goalEvents = 0
    private var musicStarts = 0
    private var musicFailures = 0
    private var visualCandidates = 0
    @Volatile var lastGoalMillis: Long = 0L

    @Synchronized
    fun update(crop: Bitmap?, raw: String, parsed: String) {
        if (crop != null && !crop.isRecycled) {
            val replacement = crop.copy(Bitmap.Config.ARGB_8888, false)
            val previous = lastCrop
            lastCrop = replacement
            if (previous != null && previous !== displayedPreview &&
                previous !== replacement && !previous.isRecycled
            ) previous.recycle()
        }
        lastRawText = raw
        lastParsed = parsed
        lastUpdateMillis = System.currentTimeMillis()
    }

    @Synchronized
    fun updateFrameInsight(insight: FrameInsight) {
        lastFrameInsight = insight.summary()
        if (insight.possibleGoalMoment) {
            visualCandidates++
            lastGoalInfo = "Görsel kale adayı: " + visualCandidates +
                " (takım henüz belirlenmedi)"
        }
    }

    @Synchronized
    fun recordGoal(result: GoalResult, musicPlayed: Boolean? = null) {
        goalEvents++
        lastGoalMillis = System.currentTimeMillis()
        when (result) {
            GoalResult.OUR_GOAL -> {
                if (musicPlayed == true) musicStarts++ else musicFailures++
                lastGoalInfo = "BJK gol olayı: " + goalEvents + " • marş " +
                    if (musicPlayed == true) "başladı (" + musicStarts + " kez)"
                    else "başlatılamadı (" + musicFailures + " başarısız)"
            }
            GoalResult.OPPONENT_GOAL ->
                lastGoalInfo = "Rakip gol olayı: " + goalEvents + " • marş çalınmadı"
            GoalResult.UNKNOWN -> lastGoalInfo = "Belirsiz skor olayı: " + goalEvents
            GoalResult.NO_GOAL -> lastGoalInfo = "Skor değişmedi"
        }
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
