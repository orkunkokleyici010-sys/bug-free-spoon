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
    private lateinit var musicPlayer: GoalMusicPlayer

    private val detector = GoalDetector()
    private val processingFrame = AtomicBoolean(false)
    private var lastAnalysisAt = 0L
    private var activeSide: TeamSide? = null
    private var candidateSide: TeamSide? = null
    private var candidateSideCount = 0
    private var confirmedScore: MatchScore? = null
    private var candidateScore: MatchScore? = null
    private var candidateScoreCount = 0
    private var lastStatus = "Ekran izni bekleniyor"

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
        scoreboardOcr = ScoreboardOcr(this)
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
            updateStatus("İzleme açık — skor tabelasında BJK aranıyor")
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
            if (Settings.appInForeground ||
                now - lastAnalysisAt < ANALYSIS_INTERVAL_MS ||
                !processingFrame.compareAndSet(false, true)
            ) {
                reader.acquireLatestImage()?.close()
                return@setOnImageAvailableListener
            }
            lastAnalysisAt = now

            val image = reader.acquireLatestImage()
            if (image == null) {
                processingFrame.set(false)
                return@setOnImageAvailableListener
            }

            val bitmap = try {
                imageToBitmap(image)
            } catch (_: Exception) {
                null
            } finally {
                image.close()
            }

            if (bitmap == null) {
                processingFrame.set(false)
                return@setOnImageAvailableListener
            }

            scoreboardOcr?.analyze(bitmap) { reading ->
                try {
                    handleReading(reading)
                } finally {
                    if (!bitmap.isRecycled) bitmap.recycle()
                    processingFrame.set(false)
                }
            } ?: run {
                bitmap.recycle()
                processingFrame.set(false)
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

    private fun handleReading(reading: ScoreboardReading) {
        val side = reading.ourSide
        val score = reading.score

        if (side == null) {
            candidateSide = null
            candidateSideCount = 0
            candidateScore = null
            candidateScoreCount = 0
            if (activeSide == null) {
                updateStatus("BJK tabelada okunamadı — marş güvenlik için beklemede")
            }
            return
        }

        if (side != candidateSide) {
            candidateSide = side
            candidateSideCount = 1
        } else {
            candidateSideCount++
        }

        // Require two consecutive recognitions before accepting a side change.
        if (activeSide != side && candidateSideCount >= REQUIRED_CONFIRMATIONS) {
            activeSide = side
            detector.setOurTeam(side)
            confirmedScore = null
            candidateScore = null
            candidateScoreCount = 0
            updateStatus("BJK ${if (side == TeamSide.LEFT) "sol" else "sağ"} tarafta tanındı; skor doğrulanıyor")
        }

        if (activeSide != side) return
        if (score == null) {
            candidateScore = null
            candidateScoreCount = 0
            return
        }

        val previousConfirmed = confirmedScore
        if (previousConfirmed == null) {
            confirmedScore = score
            detector.update(score) // Seed the detector; this is not a goal event.
            updateStatus("BJK tanındı — skor takibi aktif (${score.leftGoals}-${score.rightGoals})")
            return
        }

        if (score == previousConfirmed) {
            candidateScore = null
            candidateScoreCount = 0
            return
        }

        if (score != candidateScore) {
            candidateScore = score
            candidateScoreCount = 1
            return
        }

        candidateScoreCount++
        if (candidateScoreCount < REQUIRED_CONFIRMATIONS) return

        confirmedScore = score
        candidateScore = null
        candidateScoreCount = 0

        when (detector.update(score)) {
            GoalResult.OUR_GOAL -> {
                val played = musicPlayer.play()
                updateStatus(
                    if (played) "BJK GOLÜ! Gol marşı çalıyor 🦅"
                    else "BJK golü algılandı; gol_marsi.mp3 dosyası eklenmemiş"
                )
            }
            GoalResult.OPPONENT_GOAL -> {
                musicPlayer.stop()
                updateStatus("Rakip golü — marş çalınmadı")
            }
            GoalResult.NO_GOAL -> updateStatus("Skor sabit — izleme sürüyor")
            GoalResult.UNKNOWN -> updateStatus("Skor değişti fakat gol tarafı doğrulanamadı")
        }
    }

    private fun updateStatus(message: String) {
        if (message == lastStatus) return
        lastStatus = message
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
            .setContentTitle("eFootball Goal Anthem")
            .setContentText(message)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentIntent(openApp)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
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
        private const val ANALYSIS_INTERVAL_MS = 600L
        private const val REQUIRED_CONFIRMATIONS = 2
    }
}
