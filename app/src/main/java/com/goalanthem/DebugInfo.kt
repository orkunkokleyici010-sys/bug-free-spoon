package com.goalanthem

import android.graphics.Bitmap
import java.text.SimpleDateFormat
import java.util.ArrayDeque
import java.util.Date
import java.util.Locale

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

    // Short mixed history shown on screen.
    private val history = ArrayDeque<String>()
    // Longer separate logs used only for the shared report, so frequent OCR lines
    // never push the rare goal/decision events out of the report.
    private val eventLog = ArrayDeque<String>()
    private val ocrLog = ArrayDeque<String>()
    private val clock = SimpleDateFormat("HH:mm:ss", Locale.US)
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
                "metin=$raw",
            isEvent = false
        )
    }

    @Synchronized
    fun recordDiagnostic(message: String) {
        appendHistory("OLAY: " + message.take(180), isEvent = true)
    }

    @Synchronized
    private fun appendHistory(line: String, isEvent: Boolean) {
        history.addLast(line)
        while (history.size > HISTORY_LIMIT) history.removeFirst()
        lastOcrHistory = history.joinToString("\n")

        val stamped = clock.format(Date()) + " " + line
        if (isEvent) {
            eventLog.addLast(stamped)
            while (eventLog.size > EVENT_LOG_LIMIT) eventLog.removeFirst()
        } else {
            ocrLog.addLast(stamped)
            while (ocrLog.size > OCR_LOG_LIMIT) ocrLog.removeFirst()
        }
    }

    @Synchronized
    fun diagnosticReport(): String {
        return buildString {
            appendLine("Goal Anthem hata raporu (${clock.format(Date())})")
            appendLine("Son durum: $lastStatus")
            appendLine("Son ayrıştırma: $lastParsed")
            appendLine("Son gol: $lastGoalInfo")
            appendLine("Görsel analiz: $lastFrameInsight")
            appendLine("Ham OCR: $lastRawText")
            appendLine()
            appendLine("Olaylar (son ${eventLog.size}, saatli):")
            eventLog.forEach { appendLine(it) }
            appendLine()
            appendLine("Son OCR okumaları (son ${ocrLog.size}, saatli):")
            ocrLog.forEach { appendLine(it) }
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
        appendHistory(lastGoalInfo, isEvent = true)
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
    private const val EVENT_LOG_LIMIT = 80
    private const val OCR_LOG_LIMIT = 40
}
