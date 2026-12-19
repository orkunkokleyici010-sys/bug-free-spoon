package com.goalanthem

import android.graphics.Bitmap
import java.util.ArrayDeque

/** Keeps the last sampled full-screen preview and a short OCR decision history. */
object DebugInfo {
    @Volatile var lastCrop: Bitmap? = null
    @Volatile var lastRawText: String = "Henüz okuma yok"
    @Volatile var lastParsed: String = "-"
    @Volatile var lastStatus: String = "-"
    @Volatile var lastFrameInsight: String = "Canlı analiz bekleniyor"
    @Volatile var lastGoalInfo: String = "Henüz gol olayı yok"
    @Volatile var lastOcrHistory: String = "Henüz OCR kaydı yok"
    @Volatile var lastUpdateMillis: Long = 0L

    private var displayedPreview: Bitmap? = null
    private var goalEvents = 0
    private var musicStarts = 0
    private var musicFailures = 0
    private var visualCandidates = 0
    private val history = ArrayDeque<String>()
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
    fun recordOcrReading(
        reading: ScoreboardReading,
        lockedSide: TeamSide?,
        trustedScore: MatchScore?,
        votes: String
    ) {
        val raw = reading.rawText.replace(Regex("\\s+"), " ").take(110)
        val score = reading.score?.let { "${it.leftGoals}-${it.rightGoals}" } ?: "?"
        val trusted = trustedScore?.let { "${it.leftGoals}-${it.rightGoals}" } ?: "?"
        appendHistory(
            "OCR BJK=${reading.ourSide ?: "-"} kilit=${lockedSide ?: "-"} " +
                "oy=$votes skor=$score referans=$trusted menü=${reading.goalCelebrationMenuDetected} " +
                "metin=$raw"
        )
    }

    @Synchronized
    fun recordDiagnostic(message: String) {
        appendHistory("OLAY: " + message.take(180))
    }

    @Synchronized
    private fun appendHistory(line: String) {
        history.addLast(line)
        while (history.size > HISTORY_LIMIT) history.removeFirst()
        lastOcrHistory = history.joinToString("\n")
    }

    @Synchronized
    fun diagnosticReport(): String {
        return buildString {
            appendLine("Goal Anthem hata raporu")
            appendLine("Son durum: $lastStatus")
            appendLine("Son ayrıştırma: $lastParsed")
            appendLine("Son gol: $lastGoalInfo")
            appendLine("Görsel analiz: $lastFrameInsight")
            appendLine("Ham OCR: $lastRawText")
            appendLine("Geçmiş:")
            appendLine(lastOcrHistory)
        }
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
        val description = when (result) {
            GoalResult.OUR_GOAL -> {
                if (musicPlayed == true) musicStarts++ else musicFailures++
                "BJK golü • marş " +
                    if (musicPlayed == true) "başladı ($musicStarts kez)"
                    else "başlatılamadı ($musicFailures başarısız)"
            }
            GoalResult.OPPONENT_GOAL -> "Rakip golü • marş çalınmadı"
            GoalResult.UNKNOWN -> "Belirsiz skor olayı"
            GoalResult.NO_GOAL -> "Skor değişmedi"
        }
        lastGoalInfo = "Gol olayı $goalEvents: $description"
        appendHistory(lastGoalInfo)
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

    private const val HISTORY_LIMIT = 12
}
