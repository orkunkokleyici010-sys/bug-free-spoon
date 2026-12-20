package com.goalanthem

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.ClipData
import android.content.ClipboardManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.content.pm.PackageManager
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.ImageView
import android.widget.ScrollView
import android.widget.SeekBar
import android.os.Handler
import android.os.Looper
import android.media.projection.MediaProjectionConfig
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView

class MainActivity : Activity() {

    private lateinit var statusView: TextView
    private lateinit var musicPlayer: GoalMusicPlayer

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        musicPlayer = GoalMusicPlayer(this)
        buildInterface()
    }

    private fun buildInterface() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(22), dp(28), dp(22), dp(24))
            setBackgroundColor(Color.rgb(15, 24, 39))
        }

        val title = TextView(this).apply {
            text = "⚽ eFootball Goal Anthem"
            textSize = 25f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
        }
        root.addView(title, matchWidthWrapHeight())

        val subtitle = TextView(this).apply {
            text = "BJK golünde marş • Rakip golünde sessizlik"
            textSize = 14f
            setTextColor(Color.rgb(190, 202, 219))
            gravity = Gravity.CENTER
            setPadding(0, dp(12), 0, dp(22))
        }
        root.addView(subtitle, matchWidthWrapHeight())

        // A manual side lock avoids relying on a single imperfect OCR team-label read.
        val sidePreferences = getSharedPreferences(SIDE_PREFERENCES, Context.MODE_PRIVATE)
        val sideHeading = TextView(this).apply {
            text = "BJK skor tabelasında hangi tarafta?"
            textSize = 14f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(4))
        }
        root.addView(sideHeading, matchWidthWrapHeight())

        val sideGroup = RadioGroup(this).apply {
            orientation = RadioGroup.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val sideOptions = listOf(
            "AUTO" to "Otomatik",
            "LEFT" to "BJK solda",
            "RIGHT" to "BJK sağda"
        )
        val sideRadioIds = sideOptions.associate { (value, label) ->
            val radio = RadioButton(this).apply {
                id = View.generateViewId()
                text = label
                textSize = 13f
                setTextColor(Color.rgb(220, 229, 241))
                buttonTintList = android.content.res.ColorStateList.valueOf(
                    Color.rgb(213, 173, 67)
                )
            }
            sideGroup.addView(radio, RadioGroup.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            ))
            value to radio.id
        }
        val savedSide = sidePreferences.getString(KEY_OUR_SIDE, "AUTO") ?: "AUTO"
        sideGroup.check(sideRadioIds[savedSide] ?: sideRadioIds.getValue("AUTO"))
        sideGroup.setOnCheckedChangeListener { _, checkedId ->
            val selected = sideRadioIds.entries.firstOrNull { it.value == checkedId }?.key
                ?: "AUTO"
            sidePreferences.edit().putString(KEY_OUR_SIDE, selected).apply()
            if (::statusView.isInitialized) {
                statusView.text = when (selected) {
                    "LEFT" -> "BJK sol taraf olarak sabitlendi."
                    "RIGHT" -> "BJK sağ taraf olarak sabitlendi."
                    else -> "BJK tarafı otomatik tanınacak."
                }
            }
        }
        root.addView(sideGroup, matchWidthWrapHeight())

        val sideHelp = TextView(this).apply {
            text = "Daha doğru sınıflandırma için maça başlamadan önce tabelada BJK'nın bulunduğu tarafı seç. Emin değilsen Otomatik'i kullan."
            textSize = 11f
            setTextColor(Color.rgb(165, 179, 199))
            gravity = Gravity.CENTER
            setPadding(0, 0, 0, dp(14))
        }
        root.addView(sideHelp, matchWidthWrapHeight())

        statusView = TextView(this).apply {
            text = "Hazır. Önce MP3 dosyanı ekleyebilir, sonra ekran iznini başlatabilirsin."
            textSize = 15f
            setTextColor(Color.WHITE)
            gravity = Gravity.CENTER
            setPadding(dp(14), dp(18), dp(14), dp(18))
            setBackgroundColor(Color.rgb(29, 43, 64))
        }
        root.addView(statusView, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(18) })

        root.addView(makeButton("MP3 SESİNİ TEST ET") {
            val played = musicPlayer.play()
            statusView.text = if (played) {
                "Gol marşı test için çalıyor."
            } else {
                "MP3 bulunamadı. app/src/main/res/raw/gol_marsi.mp3 konumuna ekle."
            }
        }, matchWidthWrapHeight())

        root.addView(makeButton("OTOMATİK ALGILAMAYI BAŞLAT") {
            requestCapturePermission()
        }, matchWidthWrapHeight())

        root.addView(makeButton("ALGILAMAYI DURDUR") {
            stopService(Intent(this, ScreenCaptureService::class.java))
            statusView.text = "Ekran izleme durduruldu."
        }, matchWidthWrapHeight())

        val note = TextView(this).apply {
            text = "Not: Uygulama maç ekranının tamamını izler. BJK tarafı doğrulandıktan sonra takım etiketi bir karede okunmasa bile skor takibi sürer. Marş yalnızca doğrulanmış BJK golünde çalar."
            textSize = 12f
            setTextColor(Color.rgb(165, 179, 199))
            gravity = Gravity.CENTER
            setPadding(0, dp(20), 0, 0)
        }
        root.addView(note, matchWidthWrapHeight())

        addDebugPanel(root)

        val scroll = ScrollView(this).apply {
            setBackgroundColor(Color.rgb(15, 24, 39))
            addView(root)
        }
        setContentView(scroll)
    }

    private val ui = Handler(Looper.getMainLooper())
    private lateinit var debugImage: ImageView
    private lateinit var debugText: TextView
    private var shownDebugBitmap: android.graphics.Bitmap? = null
    private val refreshDebug = object : Runnable {
        override fun run() {
            DebugInfo.lastCrop?.let { frame ->
                if (frame !== shownDebugBitmap && !frame.isRecycled) {
                    debugImage.setImageBitmap(frame)
                    DebugInfo.markDisplayed(frame)
                    shownDebugBitmap = frame
                }
            }
            val age = if (DebugInfo.lastUpdateMillis == 0L) "-" else
                "${(System.currentTimeMillis() - DebugInfo.lastUpdateMillis) / 1000} sn önce"
            debugText.text = "Son OCR: $age\n" + DebugInfo.lastParsed + "\n" +
                DebugInfo.lastFrameInsight + "\n" + DebugInfo.lastGoalInfo +
                "\nHam OCR: " + DebugInfo.lastRawText +
                "\n\nSon karar kayıtları:\n" + DebugInfo.lastOcrHistory
            ui.postDelayed(this, 1000)
        }
    }

    /** Shows what the OCR last saw in the game, and lets the user tune the crop size. */
    private fun addDebugPanel(root: LinearLayout) {
        val heading = TextView(this).apply {
            text = "🔍 Tam ekran görüntüsü ve maç analizi"
            textSize = 13f
            setTextColor(Color.rgb(213, 173, 67))
            setPadding(0, dp(20), 0, dp(6))
        }
        root.addView(heading, matchWidthWrapHeight())

        debugImage = ImageView(this).apply {
            adjustViewBounds = true
            setBackgroundColor(Color.BLACK)
        }
        root.addView(debugImage, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(8) })

        debugText = TextView(this).apply {
            textSize = 12f
            setTextColor(Color.rgb(190, 202, 219))
        }
        root.addView(debugText, matchWidthWrapHeight())

        root.addView(makeButton("OCR HATA KAYDINI KOPYALA") {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            clipboard.setPrimaryClip(
                ClipData.newPlainText("Goal Anthem hata kaydı", DebugInfo.diagnosticReport())
            )
            statusView.text = "OCR hata kaydı panoya kopyalandı."
        }, matchWidthWrapHeight())

        val explanation = TextView(this).apply {
            text = "Takım tarafı 5 OCR okumasından en az 3 oyla kilitlenir ve maç boyunca değişmez. Şüpheli skor gerilemeleri reddedilir. Hata kaydını kopyalayıp test sonrası paylaşabilirsin."
            textSize = 12f
            setTextColor(Color.rgb(165, 179, 199))
            setPadding(0, dp(8), 0, 0)
        }
        root.addView(explanation, matchWidthWrapHeight())
    }

    private fun cropSlider(label: String, min: Int, max: Int, start: Int, onChange: (Int) -> Unit): LinearLayout {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val caption = TextView(this).apply {
            text = "$label: %$start"
            textSize = 12f
            setTextColor(Color.WHITE)
        }
        val bar = SeekBar(this).apply {
            this.max = max - min
            progress = start - min
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(s: SeekBar?, value: Int, fromUser: Boolean) {
                    caption.text = "$label: %${value + min}"
                    if (fromUser) onChange(value + min)
                }
                override fun onStartTrackingTouch(s: SeekBar?) {}
                override fun onStopTrackingTouch(s: SeekBar?) {}
            })
        }
        box.addView(caption)
        box.addView(bar)
        return box
    }

    override fun onResume() {
        super.onResume()
        Settings.appInForeground = true
        ui.post(refreshDebug)
    }

    override fun onPause() {
        Settings.appInForeground = false
        ui.removeCallbacks(refreshDebug)
        super.onPause()
    }

    private fun requestCapturePermission() {
        if (Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(
                arrayOf(Manifest.permission.POST_NOTIFICATIONS),
                REQUEST_NOTIFICATIONS
            )
            statusView.text = "Bildirim izni istendi. Ardından algılamayı tekrar başlat."
            return
        }

        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE)
            as MediaProjectionManager
        val captureIntent = if (Build.VERSION.SDK_INT >= 34) {
            // Android 14+: offer only "entire screen" so a single-app capture can't be picked by mistake.
            manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            manager.createScreenCaptureIntent()
        }
        startActivityForResult(captureIntent, REQUEST_CAPTURE)
        statusView.text = "Ekran paylaşım penceresinde izin ver."
    }

    @Deprecated("MediaProjection permission result is delivered through onActivityResult on this sample.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_CAPTURE) return

        if (resultCode != RESULT_OK || data == null) {
            statusView.text = "Ekran izni verilmedi; algılama başlatılmadı."
            return
        }

        val serviceIntent = Intent(this, ScreenCaptureService::class.java).apply {
            action = ScreenCaptureService.ACTION_START
            putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, resultCode)
            putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, data)
            putExtra(
                ScreenCaptureService.EXTRA_OUR_SIDE,
                getSharedPreferences(SIDE_PREFERENCES, MODE_PRIVATE)
                    .getString(KEY_OUR_SIDE, "AUTO") ?: "AUTO"
            )
        }

        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                startForegroundService(serviceIntent)
            } else {
                startService(serviceIntent)
            }
            statusView.text = "Algılama başlatıldı. eFootball'a dön; tüm maç ekranı izlenecek."
        } catch (error: Exception) {
            statusView.text = "Servis başlatılamadı: ${error.message ?: "bilinmeyen hata"}"
        }
    }

    override fun onDestroy() {
        musicPlayer.stop()
        super.onDestroy()
    }

    private fun makeButton(label: String, action: () -> Unit): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            textSize = 14f
            setOnClickListener { action() }
        }
    }

    private fun matchWidthWrapHeight() = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.MATCH_PARENT,
        ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply {
        bottomMargin = dp(10)
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    companion object {
        private const val SIDE_PREFERENCES = "goal_anthem_side_preferences"
        private const val KEY_OUR_SIDE = "our_side"
        private const val REQUEST_CAPTURE = 7001
        private const val REQUEST_NOTIFICATIONS = 7002
    }
}
