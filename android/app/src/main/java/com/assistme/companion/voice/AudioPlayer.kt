package com.assistme.companion.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Base64
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Plays temporary base64-encoded TTS audio (from Sarvam Bulbul v3) via Android MediaPlayer
 * and deletes temporary files immediately after playback finishes or is cancelled.
 */
class AudioPlayer(private val context: Context) {

    companion object {
        private const val TAG = "AssistMeVoice"
        private const val CACHE_FILE_PREFIX = "voice_tts_"
    }

    private val lock = Any()
    private val playingFlag = AtomicBoolean(false)

    private var mediaPlayer: MediaPlayer? = null
    private var currentFile: File? = null
    private var activeCompletion: ((Boolean, String?) -> Unit)? = null

    init {
        purgeStaleCacheFiles()
    }

    fun isPlaying(): Boolean = playingFlag.get()

    fun playBase64(
        base64Audio: String,
        format: String = "wav",
        onFinished: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        val cleanBase64 = base64Audio.trim()
        if (cleanBase64.isEmpty()) {
            onFinished(false, "Empty TTS audio payload")
            return
        }

        val audioBytes = try {
            Base64.decode(cleanBase64, Base64.DEFAULT)
        } catch (e: IllegalArgumentException) {
            onFinished(false, "Invalid base64 audio: ${e.message}")
            return
        }

        if (audioBytes.isEmpty()) {
            onFinished(false, "Decoded TTS audio is empty")
            return
        }

        stop()

        val ext = when (format.lowercase()) {
            "mp3" -> "mp3"
            "aac" -> "aac"
            "ogg", "opus" -> "ogg"
            else -> "wav"
        }
        val tempFile = File(context.cacheDir, "${CACHE_FILE_PREFIX}${UUID.randomUUID()}.$ext")

        try {
            FileOutputStream(tempFile).use { it.write(audioBytes) }
        } catch (e: Exception) {
            tempFile.delete()
            onFinished(false, "Failed writing temporary TTS file: ${e.message}")
            return
        }

        val completedOnce = AtomicBoolean(false)
        val finish: (Boolean, String?) -> Unit = { ok, err ->
            if (completedOnce.compareAndSet(false, true)) {
                cleanupCurrentLockedSafely()
                onFinished(ok, err)
            }
        }
        val cancelCallback: () -> Unit = {
            if (completedOnce.compareAndSet(false, true)) {
                onFinished(false, "Playback stopped")
            }
        }

        synchronized(lock) {
            val player = MediaPlayer()
            currentFile = tempFile
            mediaPlayer = player
            activeCompletion = { _, _ -> cancelCallback() }
            playingFlag.set(true)

            try {
                player.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                player.setDataSource(tempFile.absolutePath)
                player.setOnCompletionListener {
                    Log.i(TAG, "TTS playback completed")
                    finish(true, null)
                }
                player.setOnErrorListener { _, what, extra ->
                    Log.e(TAG, "MediaPlayer error what=$what extra=$extra")
                    finish(false, "MediaPlayer error ($what/$extra)")
                    true
                }
                player.setOnPreparedListener { mp ->
                    if (playingFlag.get()) {
                        mp.start()
                        Log.i(TAG, "TTS playback started")
                    } else {
                        finish(false, "Playback cancelled before start")
                    }
                }
                player.prepareAsync()
            } catch (e: Exception) {
                Log.e(TAG, "Failed preparing TTS playback: ${e.message}")
                finish(false, "Failed preparing playback: ${e.message}")
            }
        }
    }

    fun stop() {
        val pendingCallback: ((Boolean, String?) -> Unit)?
        synchronized(lock) {
            pendingCallback = activeCompletion
            activeCompletion = null
            playingFlag.set(false)
            releasePlayerLocked()
        }
        pendingCallback?.invoke(false, "Playback stopped")
    }

    private fun cleanupCurrentLockedSafely() {
        synchronized(lock) {
            activeCompletion = null
            playingFlag.set(false)
            releasePlayerLocked()
        }
    }

    private fun releasePlayerLocked() {
        mediaPlayer?.let { mp ->
            try {
                if (mp.isPlaying) {
                    mp.stop()
                }
            } catch (_: Exception) {
            }
            try {
                mp.reset()
            } catch (_: Exception) {
            }
            try {
                mp.release()
            } catch (_: Exception) {
            }
        }
        mediaPlayer = null
        currentFile?.delete()
        currentFile = null
    }

    private fun purgeStaleCacheFiles() {
        try {
            context.cacheDir.listFiles()?.forEach { file ->
                if (file.name.startsWith(CACHE_FILE_PREFIX)) {
                    file.delete()
                }
            }
        } catch (_: Exception) {
        }
    }
}
