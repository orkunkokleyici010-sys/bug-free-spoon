package com.goalanthem

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import android.content.pm.ServiceInfo
import java.util.concurrent.atomic.AtomicBoolean

class ScreenCaptureService : Service() {

    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: android.media.ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var scoreboardOcr: ScoreboardOcr? = null
    private val frameAnalyzer = GameFrameAnalyzer()
    private lateinit var musicPlayer: GoalMusicPlayer

    private val detector = GoalDetector()
    private val ocrProcessing = AtomicBoolean(false)
    private var lastVisualAnalysisAt = 0L
    private var lastOcrAt = 0L
    private var activeSide: TeamSide? = null
    private val sideConsensus = TeamSideConsensus()
    private var confirmedScore: MatchScore? = null
    private var candidateScore: MatchScore? = null
    private var candidateScoreCount = 0
    private var candidateScoreAt = 0L
    private var lastGoalCueAt = 0L
    private var regressionScore: MatchScore? = null
    private var regressionCount = 0
    private var regressionAt = 0L
    private var contradictionCount = 0
    private var lastStatus = "Ekran izni bekleniyor"
    private var currentMessage = "Ekran izni bekleniyor"

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            stopCapture(stopProjection = false)
            stopSelf()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        musicPlayer = GoalMusicPlayer(this)
        scoreboardOcr = ScoreboardOcr()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action != ACTION_START) {
            stopSelf()
            return START_NOT_STICKY
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, 0)
        @Suppress("DEPRECATION")
        val resultData = intent.getParcelableExtra<Intent>(EXTRA_RESULT_DATA)
        if (resultCode == 0 || resultData == null) {
            stopSelf()
            return START_NOT_STICKY
        }

        try {
            val notification = buildNotification("Ekran izni etkinleştiriliyor")
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }

            val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
                as MediaProjectionManager
            projection = manager.getMediaProjection(resultCode, resultData)
            projection?.registerCallback(projectionCallback, Handler(mainLooper))
            startFrameCapture()
            updateStatus("İzleme açık — tam ekran ve skor tabelası analiz ediliyor")
        } catch (security: SecurityException) {
            updateStatus("Ekran yakalama izni başlatılamadı: ${security.message}")
            stopSelf()
        } catch (error: Exception) {
            updateStatus("Başlatma hatası: ${error.message ?: "bilinmeyen hata"}")
            stopSelf()
        }

        return START_NOT_STICKY
    }

    private fun startFrameCapture() {
        val windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        val width: Int
        val height: Int
        val density: Int
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val bounds = windowManager.maximumWindowMetrics.bounds
            // eFootball is landscape-only: always capture as landscape.
            width = maxOf(bounds.width(), bounds.height()).coerceAtLeast(1)
            height = minOf(bounds.width(), bounds.height()).coerceAtLeast(1)
            density = resources.configuration.densityDpi
        } else {
            val metrics = DisplayMetrics()
            @Suppress("DEPRECATION")
            windowManager.defaultDisplay.getRealMetrics(metrics)
            width = maxOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(1)
            height = minOf(metrics.widthPixels, metrics.heightPixels).coerceAtLeast(1)
            density = metrics.densityDpi
        }

        captureThread = HandlerThread("GoalAnthemScreenReader").also { it.start() }
        captureHandler = Handler(captureThread!!.looper)
        imageReader = android.media.ImageReader.newInstance(
            width,
            height,
            PixelFormat.RGBA_8888,
            2
        )

        imageReader?.setOnImageAvailableListener({ reader ->
            val now = SystemClock.elapsedRealtime()
            val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
            try {
                if (Settings.appInForeground) return@setOnImageAvailableListener

                // Fast path: small full-screen sample at 10 FPS, never waits for OCR.
                if (now - lastVisualAnalysisAt >= VISUAL_INTERVAL_MS) {
                    lastVisualAnalysisAt = now
                    try {
                        val sample = imageToSampleBitmap(image)
                        val insight = frameAnalyzer.analyze(sample, now)
                        sample.recycle()
                        DebugInfo.updateFrameInsight(insight)
                    } catch (error: Exception) {
                        updateStatus("Canlı görüntü analizi hatası: " +
                            (error.message ?: "bilinmeyen hata"))
                    }
                }

                // Slow path: OCR is independent and used only for team/score verification.
                if (now - lastOcrAt >= OCR_INTERVAL_MS &&
                    ocrProcessing.compareAndSet(false, true)
                ) {
                    lastOcrAt = now
                    val bitmap = try {
                        imageToBitmap(image)
                    } catch (error: Exception) {
                        ocrProcessing.set(false)
                        updateStatus("Skor görüntüsü alınamadı: " +
                            (error.message ?: "bilinmeyen hata"))
                        null
                    }

                    if (bitmap != null) {
                        try {
                            scoreboardOcr?.analyze(bitmap) { reading ->
                                try {
                                    handleReading(reading)
                                } finally {
                                    if (!bitmap.isRecycled) bitmap.recycle()
                                    ocrProcessing.set(false)
                                }
                            } ?: run {
                                bitmap.recycle()
                                ocrProcessing.set(false)
                            }
                        } catch (error: Exception) {
                            if (!bitmap.isRecycled) bitmap.recycle()
                            ocrProcessing.set(false)
                            updateStatus("Skor OCR hatası: " +
                                (error.message ?: "bilinmeyen hata"))
                        }
                    }
                }
            } finally {
                image.close()
            }
        }, captureHandler)

        val activeProjection = projection
            ?: throw IllegalStateException("MediaProjection oluşturulamadı")
        val surface = imageReader?.surface
            ?: throw IllegalStateException("Ekran yakalama yüzeyi oluşturulamadı")
        virtualDisplay = activeProjection.createVirtualDisplay(
            "GoalAnthemCapture",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            surface,
            null,
            captureHandler
        ) ?: throw IllegalStateException("Sanal ekran oluşturulamadı")
    }

    private fun imageToBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + rowPadding / pixelStride

        val padded = Bitmap.createBitmap(
            paddedWidth,
            image.height,
            Bitmap.Config.ARGB_8888
        )
        buffer.rewind()
        padded.copyPixelsFromBuffer(buffer)

        val exact = Bitmap.createBitmap(padded, 0, 0, image.width, image.height)
        padded.recycle()
        return exact
    }

    /** Samples RGBA pixels directly from Image without allocating a full-size bitmap. */
    private fun imageToSampleBitmap(image: Image): Bitmap {
        val plane = image.planes[0]
        val buffer = plane.buffer.duplicate()
        val base = buffer.position()
        val outWidth = minOf(SAMPLE_WIDTH, image.width)
        val outHeight = (image.height * (outWidth.toFloat() / image.width))
            .toInt().coerceAtLeast(1)
        val pixels = IntArray(outWidth * outHeight)
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride

        for (y in 0 until outHeight) {
            val sourceY = (y.toLong() * image.height / outHeight).toInt()
            val rowStart = base + sourceY * rowStride
            for (x in 0 until outWidth) {
                val sourceX = (x.toLong() * image.width / outWidth).toInt()
                val offset = rowStart + sourceX * pixelStride
                val red = buffer.get(offset).toInt() and 0xFF
                val green = buffer.get(offset + 1).toInt() and 0xFF
                val blue = buffer.get(offset + 2).toInt() and 0xFF
                val alpha = buffer.get(offset + 3).toInt() and 0xFF
                pixels[y * outWidth + x] = android.graphics.Color.argb(alpha, red, green, blue)
            }
        }
        return Bitmap.createBitmap(pixels, outWidth, outHeight, Bitmap.Config.ARGB_8888)
    }

    /**
     * Forgets the current match (side lock, score, pending confirmations) so the
     * next readings start from scratch. Used for a new match or when an earlier
     * confirmation turns out to have been wrong.
     */
    private fun resetMatchTracking(reason: String) {
        activeSide = null
        sideConsensus.reset()
        detector.reset()
        confirmedScore = null
        candidateScore = null
        candidateScoreCount = 0
        candidateScoreAt = 0L
        regressionScore = null
        regressionCount = 0
        regressionAt = 0L
        contradictionCount = 0
        lastGoalCueAt = 0L
        DebugInfo.recordDiagnostic(reason)
        updateStatus("Yeni maç algılandı — BJK tarafı yeniden doğrulanıyor")
    }

    private fun handleReading(reading: ScoreboardReading) {
        val now = SystemClock.elapsedRealtime()
        val side = reading.ourSide
        val score = reading.score

        if (reading.goalCelebrationMenuDetected) {
            lastGoalCueAt = now
            DebugInfo.lastGoalInfo =
                "Gol sonrası oyun menüsü görüldü • skor ve BJK tarafı doğrulanıyor"
        }

        // Build a small OCR majority before locking the BJK scoreboard side.
        // Once locked, a single contradictory OCR frame cannot flip the team;
        // a long unbroken run of contradictions means a new match, so relock.
        val votedSide = sideConsensus.observe(side, now)
        if (activeSide == null && votedSide != null) {
            activeSide = votedSide
            detector.setOurTeam(votedSide)
            confirmedScore = null
            candidateScore = null
            candidateScoreCount = 0
            candidateScoreAt = 0L
            contradictionCount = 0
            updateStatus(
                "BJK " + (if (votedSide == TeamSide.LEFT) "sol" else "sağ") +
                    " tarafta çoğunlukla doğrulandı; skor takibi aktif"
            )
        } else if (activeSide != null && side != null && side != activeSide) {
            contradictionCount++
            DebugInfo.recordDiagnostic(
                "Takım etiketi çelişkisi ($contradictionCount/$CONTRADICTIONS_TO_RELOCK): " +
                    "OCR=$side, kilitli BJK=$activeSide"
            )
            if (contradictionCount >= CONTRADICTIONS_TO_RELOCK) {
                resetMatchTracking("BJK tarafı art arda farklı okundu; yeni maç varsayılıyor")
                return
            }
        } else if (side != null) {
            contradictionCount = 0
        }

        DebugInfo.recordOcrReading(
            reading, activeSide, confirmedScore, sideConsensus.summary(now)
        )

        if (activeSide == null) {
            updateStatus(
                "BJK tarafı henüz net değil — " + sideConsensus.summary(now)
            )
            return
        }

        if (score == null) {
            if (candidateScore != null && now - candidateScoreAt > SCORE_CONFIRMATION_WINDOW_MS) {
                candidateScore = null
                candidateScoreCount = 0
                candidateScoreAt = 0L
            }
            if (confirmedScore == null) updateStatus("BJK tanındı — skor tabelası okunuyor")
            return
        }

        val previousConfirmed = confirmedScore
        if (previousConfirmed == null) {
            confirmedScore = score
            detector.update(score)
            candidateScore = null
            candidateScoreCount = 0
            candidateScoreAt = 0L
            updateStatus("BJK tanındı — skor takibi aktif")
            return
        }

        if (score.leftGoals < previousConfirmed.leftGoals ||
            score.rightGoals < previousConfirmed.rightGoals
        ) {
            candidateScore = null
            candidateScoreCount = 0
            candidateScoreAt = 0L
            // A single lower read is ignored as OCR noise. The same lower score
            // read repeatedly means a new match (or a wrong earlier confirmation),
            // so start over instead of staying locked out for the whole session.
            if (score == regressionScore && now - regressionAt <= SCORE_CONFIRMATION_WINDOW_MS) {
                regressionCount++
            } else {
                regressionScore = score
                regressionCount = 1
            }
            regressionAt = now
            if (regressionCount >= REGRESSION_CONFIRMATIONS) {
                resetMatchTracking(
                    "Düşük skor tekrar okundu: " +
                        previousConfirmed.leftGoals + "-" + previousConfirmed.rightGoals +
                        " → " + score.leftGoals + "-" + score.rightGoals +
                        "; yeni maç kabul edildi"
                )
            } else {
                DebugInfo.recordDiagnostic(
                    "Şüpheli skor gerilemesi bekletiliyor ($regressionCount/$REGRESSION_CONFIRMATIONS): " +
                        previousConfirmed.leftGoals + "-" + previousConfirmed.rightGoals +
                        " → " + score.leftGoals + "-" + score.rightGoals
                )
            }
            return
        }
        regressionScore = null
        regressionCount = 0

        if (score == previousConfirmed) {
            candidateScore = null
            candidateScoreCount = 0
            candidateScoreAt = 0L
            return
        }

        // Normally require two matching score readings. A recent in-game
        // "Gol Sevinci" menu is a strong post-goal cue, so the first changed
        // score can be used immediately. The BJK scoreboard side still decides
        // whether the anthem plays; the menu alone never starts music.
        val cueAge = if (lastGoalCueAt == 0L) Long.MAX_VALUE else now - lastGoalCueAt
        val recentGoalMenuCue = cueAge in 0L..GOAL_CUE_SCORE_WINDOW_MS
        val deltaLeft = score.leftGoals - previousConfirmed.leftGoals
        val deltaRight = score.rightGoals - previousConfirmed.rightGoals
        val singleGoalIncrease =
            (deltaLeft == 1 && deltaRight == 0) ||
            (deltaRight == 1 && deltaLeft == 0)
        val fastConfirmAllowed = recentGoalMenuCue && singleGoalIncrease

        if (lastGoalCueAt != 0L && !recentGoalMenuCue) lastGoalCueAt = 0L

        if (score != candidateScore || now - candidateScoreAt > SCORE_CONFIRMATION_WINDOW_MS) {
            candidateScore = score
            candidateScoreCount = 1
            candidateScoreAt = now
            if (!fastConfirmAllowed) return
        } else {
            candidateScoreCount++
            candidateScoreAt = now
            if (candidateScoreCount < REQUIRED_CONFIRMATIONS && !fastConfirmAllowed) return
        }

        confirmedScore = score
        lastGoalCueAt = 0L
        DebugInfo.recordDiagnostic(
            "Skor doğrulandı: " + score.leftGoals + "-" + score.rightGoals +
                " • BJK tarafı=" + activeSide +
                " • " + if (fastConfirmAllowed) "Gol menüsü hızlandırdı" else "çift OCR"
        )
        candidateScore = null
        candidateScoreCount = 0
        candidateScoreAt = 0L

        when (detector.update(score)) {
            GoalResult.OUR_GOAL -> {
                val played = musicPlayer.play()
                DebugInfo.recordGoal(GoalResult.OUR_GOAL, played)
                updateStatus(
                    if (played) "BJK GOLÜ! Gol marşı çalıyor 🦅"
                    else "BJK golü algılandı; gol_marsi.mp3 dosyası eklenmemiş"
                )
            }
            GoalResult.OPPONENT_GOAL -> {
                musicPlayer.stop()
                DebugInfo.recordGoal(GoalResult.OPPONENT_GOAL)
                updateStatus("Rakip golü — marş çalınmadı")
            }
            GoalResult.NO_GOAL -> {
                DebugInfo.recordGoal(GoalResult.NO_GOAL)
                updateStatus("Skor sabit — tam ekran izleme sürüyor")
            }
            GoalResult.UNKNOWN -> {
                DebugInfo.recordGoal(GoalResult.UNKNOWN)
                updateStatus("Skor değişti fakat gol tarafı doğrulanamadı")
            }
        }
    }

    /** Notification title: the tracked score from BJK's point of view, once known. */
    private fun scoreTitle(): String {
        val side = activeSide
        val score = confirmedScore
        if (side == null || score == null) return "eFootball Goal Anthem"
        val ours = if (side == TeamSide.LEFT) score.leftGoals else score.rightGoals
        val theirs = if (side == TeamSide.LEFT) score.rightGoals else score.leftGoals
        return "Skor: BJK $ours - $theirs Rakip"
    }

    private fun updateStatus(message: String) {
        // The key includes the score so the notification refreshes whenever the
        // tracked score changes, not only when the status text changes.
        val key = scoreTitle() + "|" + message
        if (key == lastStatus) return
        lastStatus = key
        currentMessage = message
        val manager = getSystemService(NotificationManager::class.java)
        manager.notify(NOTIFICATION_ID, buildNotification(message))
    }

    private fun buildNotification(message: String): Notification {
        val openApp = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle(scoreTitle())
            .setContentText(message)
            .setStyle(Notification.BigTextStyle().bigText(message))
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .build()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            "Gol marşı algılama",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "Ekran analizi çalışırken gösterilir"
        }
        getSystemService(NotificationManager::class.java)
            .createNotificationChannel(channel)
    }

    private fun stopCapture(stopProjection: Boolean) {
        try {
            musicPlayer.stop()
        } catch (_: UninitializedPropertyAccessException) {
        }
        virtualDisplay?.release()
        virtualDisplay = null
        imageReader?.setOnImageAvailableListener(null, null)
        imageReader?.close()
        imageReader = null
        scoreboardOcr?.close()
        scoreboardOcr = null
        frameAnalyzer.reset()
        lastGoalCueAt = 0L
        lastVisualAnalysisAt = 0L
        lastOcrAt = 0L
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null

        val currentProjection = projection
        projection = null
        if (stopProjection) {
            try {
                currentProjection?.stop()
            } catch (_: Exception) {
            }
        }
    }

    override fun onDestroy() {
        stopCapture(stopProjection = true)
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.goalanthem.action.START"
        const val EXTRA_RESULT_CODE = "extra_result_code"
        const val EXTRA_RESULT_DATA = "extra_result_data"

        private const val CHANNEL_ID = "goal_anthem_capture"
        private const val NOTIFICATION_ID = 4103
        private const val VISUAL_INTERVAL_MS = 100L
        private const val OCR_INTERVAL_MS = 400L
        private const val SAMPLE_WIDTH = 480
        private const val REQUIRED_CONFIRMATIONS = 2
        private const val REGRESSION_CONFIRMATIONS = 3
        private const val CONTRADICTIONS_TO_RELOCK = 6
        private const val SCORE_CONFIRMATION_WINDOW_MS = 1800L
        private const val GOAL_CUE_SCORE_WINDOW_MS = 12_000L
    }
}
