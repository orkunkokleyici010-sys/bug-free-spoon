package com.goalanthem

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer

/** Plays res/raw/gol_marsi.mp3 when the user supplies the file; ducks the game audio meanwhile. */
class GoalMusicPlayer(context: Context) {
    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var player: MediaPlayer? = null
    private var focusRequest: AudioFocusRequest? = null

    /** Returns false when the MP3 has not been added or cannot be opened. */
    fun play(): Boolean {
        stop()

        val resourceId = appContext.resources.getIdentifier(
            "gol_marsi",
            "raw",
            appContext.packageName
        )
        if (resourceId == 0) return false

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
            .build()

        val created = MediaPlayer.create(
            appContext,
            resourceId,
            attributes,
            audioManager.generateAudioSessionId()
        ) ?: return false

        created.setOnCompletionListener { completed ->
            if (player === completed) {
                player = null
                abandonFocus()
            }
            completed.release()
        }
        created.setOnErrorListener { failed, _, _ ->
            if (player === failed) {
                player = null
                abandonFocus()
            }
            failed.release()
            true
        }

        requestFocus(attributes)
        player = created
        return try {
            created.start()
            true
        } catch (_: IllegalStateException) {
            stop()
            false
        }
    }

    fun stop() {
        val current = player
        player = null
        if (current != null) {
            try {
                if (current.isPlaying) current.stop()
            } catch (_: IllegalStateException) {
                // The player may already have completed or failed.
            } finally {
                current.release()
            }
        }
        abandonFocus()
    }

    private fun requestFocus(attributes: AudioAttributes) {
        val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attributes)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener { }
            .build()
        focusRequest = request
        audioManager.requestAudioFocus(request)
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }
}
