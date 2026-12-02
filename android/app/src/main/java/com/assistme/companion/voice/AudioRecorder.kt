package com.assistme.companion.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Push-to-talk native microphone audio capture writing short-lived 16kHz mono PCM WAV files
 * into app cache for transcription. Never stores audio permanently and never runs always-on listening.
 */
class AudioRecorder(private val context: Context) {

    companion object {
        private const val TAG = "AssistMeVoice"
        const val SAMPLE_RATE = 16000
        const val CHANNELS = 1
        const val BITS_PER_SAMPLE = 16
        const val DEFAULT_MAX_DURATION_MS = 28_000L
        private const val MIN_DURATION_MS = 300L
        private const val MIN_PCM_BYTES = 3200L
        private const val WAV_HEADER_BYTES = 44
        private const val CACHE_FILE_PREFIX = "voice_rec_"
    }

    sealed class StartResult {
        data class Started(val filePath: String) : StartResult()
        data class Failed(val code: String, val messageMl: String) : StartResult()
    }

    sealed class StopResult {
        data class Recorded(
            val filePath: String,
            val durationMs: Long,
            val byteSize: Long,
            val mimeType: String = "audio/wav"
        ) : StopResult()

        data class Failed(val code: String, val messageMl: String) : StopResult()
    }

    private val lock = Any()
    private val recordingFlag = AtomicBoolean(false)

    private var audioRecord: AudioRecord? = null
    private var workerThread: Thread? = null
    private var workerLatch: CountDownLatch? = null
    private var currentFile: File? = null
    private var startElapsedMs: Long = 0L
    private var totalPcmBytes: Long = 0L
    private var readErrorOccurred = false

    init {
        purgeStaleCacheFiles()
    }

    fun hasPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isRecording(): Boolean = recordingFlag.get()

    @SuppressLint("MissingPermission")
    fun start(
        maxDurationMs: Long = DEFAULT_MAX_DURATION_MS,
        onMaxDurationReached: (() -> Unit)? = null
    ): StartResult {
        synchronized(lock) {
            if (recordingFlag.get()) {
                return StartResult.Failed(
                    code = "ALREADY_RECORDING",
                    messageMl = "ഇപ്പോൾ തന്നെ റെക്കോർഡിംഗ് നടക്കുകയാണ്."
                )
            }
            if (!hasPermission()) {
                return StartResult.Failed(
                    code = "MIC_PERMISSION_DENIED",
                    messageMl = "സംസാരിക്കാൻ മൈക്രോഫോൺ അനുമതി ആവശ്യമാണ്."
                )
            }

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            )
            if (minBuf <= 0) {
                return StartResult.Failed(
                    code = "AUDIO_INIT_FAILED",
                    messageMl = "മൈക്രോഫോൺ തുടങ്ങാൻ കഴിഞ്ഞില്ല."
                )
            }

            val bufferSize = maxOf(minBuf * 2, 4096)
            val recorder = try {
                AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    bufferSize
                )
            } catch (e: Exception) {
                Log.e(TAG, "AudioRecord creation failed: ${e.message}")
                null
            }

            if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder?.release()
                return StartResult.Failed(
                    code = "AUDIO_INIT_FAILED",
                    messageMl = "മൈക്രോഫോൺ തുടങ്ങാൻ കഴിഞ്ഞില്ല."
                )
            }

            val outFile = File(context.cacheDir, "${CACHE_FILE_PREFIX}${UUID.randomUUID()}.wav")
            try {
                FileOutputStream(outFile).use { fos ->
                    fos.write(ByteArray(WAV_HEADER_BYTES))
                }
            } catch (e: IOException) {
                recorder.release()
                outFile.delete()
                return StartResult.Failed(
                    code = "FILE_CREATE_FAILED",
                    messageMl = "ശബ്ദം താൽക്കാലികമായി സൂക്ഷിക്കാൻ കഴിഞ്ഞില്ല."
                )
            }

            val boundedMaxMs = maxDurationMs.coerceIn(3_000L, 29_000L)
            audioRecord = recorder
            currentFile = outFile
            totalPcmBytes = 0L
            readErrorOccurred = false
            startElapsedMs = SystemClock.elapsedRealtime()
            val latch = CountDownLatch(1)
            workerLatch = latch
            recordingFlag.set(true)

            try {
                recorder.startRecording()
            } catch (e: Exception) {
                recordingFlag.set(false)
                audioRecord = null
                currentFile = null
                workerLatch = null
                recorder.release()
                outFile.delete()
                Log.e(TAG, "AudioRecord startRecording failed: ${e.message}")
                return StartResult.Failed(
                    code = "RECORDING_START_FAILED",
                    messageMl = "റെക്കോർഡിംഗ് തുടങ്ങാൻ കഴിഞ്ഞില്ല."
                )
            }

            val thread = Thread(
                {
                    var hitMaxDuration = false
                    try {
                        writePcmLoop(recorder, outFile, bufferSize, boundedMaxMs) {
                            hitMaxDuration = true
                        }
                    } finally {
                        latch.countDown()
                    }
                    if (hitMaxDuration) {
                        onMaxDurationReached?.invoke()
                    }
                },
                "AssistMeVoiceRecorder"
            )
            workerThread = thread
            thread.start()

            Log.i(TAG, "Recording started (maxDurationMs=$boundedMaxMs)")
            return StartResult.Started(outFile.absolutePath)
        }
    }

    fun stop(): StopResult {
        val recorder: AudioRecord?
        val file: File?
        val latch: CountDownLatch?
        val elapsedMs: Long

        synchronized(lock) {
            if (!recordingFlag.get() && audioRecord == null) {
                return StopResult.Failed(
                    code = "NOT_RECORDING",
                    messageMl = "റെക്കോർഡിംഗ് നടക്കുന്നില്ല."
                )
            }
            recordingFlag.set(false)
            recorder = audioRecord
            file = currentFile
            latch = workerLatch
            elapsedMs = SystemClock.elapsedRealtime() - startElapsedMs
        }

        try {
            recorder?.let {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    it.stop()
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Error stopping AudioRecord: ${e.message}")
        }

        try {
            latch?.await(1500L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        val pcmBytes: Long
        val hadReadError: Boolean
        synchronized(lock) {
            releaseRecorderLocked()
            pcmBytes = totalPcmBytes
            hadReadError = readErrorOccurred
            currentFile = null
        }

        if (file == null || !file.exists()) {
            return StopResult.Failed(
                code = "AUDIO_FILE_MISSING",
                messageMl = "റെക്കോർഡിംഗ് ലഭിച്ചില്ല. ദയവായി വീണ്ടും ശ്രമിക്കൂ."
            )
        }

        if (hadReadError) {
            file.delete()
            return StopResult.Failed(
                code = "RECORDING_READ_ERROR",
                messageMl = "ശബ്ദം പകർത്തുന്നതിൽ പിശക് സംഭവിച്ചു. ദയവായി വീണ്ടും ശ്രമിക്കൂ."
            )
        }

        if (elapsedMs < MIN_DURATION_MS || pcmBytes < MIN_PCM_BYTES) {
            file.delete()
            return StopResult.Failed(
                code = "EMPTY_AUDIO",
                messageMl = "ശബ്ദം ഒന്നും കേട്ടില്ല. മൈക്കിൽ അമർത്തി വ്യക്തമായി സംസാരിക്കൂ."
            )
        }

        return try {
            writeWavHeader(file, pcmBytes)
            val totalSize = file.length()
            Log.i(TAG, "Recording finalized (durationMs=$elapsedMs, bytes=$totalSize)")
            StopResult.Recorded(
                filePath = file.absolutePath,
                durationMs = elapsedMs,
                byteSize = totalSize
            )
        } catch (e: IOException) {
            file.delete()
            Log.e(TAG, "Failed writing WAV header: ${e.message}")
            StopResult.Failed(
                code = "AUDIO_FINALIZE_FAILED",
                messageMl = "ശബ്ദം തയ്യാറാക്കാൻ കഴിഞ്ഞില്ല. ദയവായി വീണ്ടും ശ്രമിക്കൂ."
            )
        }
    }

    fun cancel() {
        val recorder: AudioRecord?
        val file: File?
        val latch: CountDownLatch?

        synchronized(lock) {
            recordingFlag.set(false)
            recorder = audioRecord
            file = currentFile
            latch = workerLatch
        }

        try {
            recorder?.let {
                if (it.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    it.stop()
                }
            }
        } catch (_: Exception) {
        }

        try {
            latch?.await(1000L, TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
        }

        synchronized(lock) {
            releaseRecorderLocked()
            currentFile = null
        }

        file?.delete()
        Log.i(TAG, "Recording cancelled and resources released")
    }

    fun cleanupFile(filePath: String?) {
        if (filePath.isNullOrBlank()) return
        try {
            val file = File(filePath)
            if (file.exists() && file.parentFile == context.cacheDir) {
                file.delete()
            }
        } catch (_: Exception) {
        }
    }

    private fun writePcmLoop(
        recorder: AudioRecord,
        outFile: File,
        bufferSize: Int,
        maxDurationMs: Long,
        onLimitHit: () -> Unit
    ) {
        val buffer = ByteArray(bufferSize)
        var bytesWritten = 0L
        var limitHit = false

        try {
            FileOutputStream(outFile, true).use { fos ->
                while (recordingFlag.get()) {
                    if (SystemClock.elapsedRealtime() - startElapsedMs >= maxDurationMs) {
                        recordingFlag.set(false)
                        limitHit = true
                        break
                    }
                    val read = recorder.read(buffer, 0, buffer.size)
                    if (read > 0) {
                        fos.write(buffer, 0, read)
                        bytesWritten += read
                    } else if (read < 0) {
                        Log.e(TAG, "AudioRecord.read error code=$read")
                        synchronized(lock) { readErrorOccurred = true }
                        break
                    }
                }
                fos.flush()
            }
        } catch (e: IOException) {
            Log.e(TAG, "Audio write IOException: ${e.message}")
            synchronized(lock) { readErrorOccurred = true }
        } finally {
            synchronized(lock) {
                totalPcmBytes = bytesWritten
            }
        }

        if (limitHit) {
            onLimitHit()
        }
    }

    private fun writeWavHeader(file: File, pcmDataSize: Long) {
        val byteRate = SAMPLE_RATE * CHANNELS * (BITS_PER_SAMPLE / 8)
        val blockAlign = (CHANNELS * (BITS_PER_SAMPLE / 8)).toShort()
        val header = ByteBuffer.allocate(WAV_HEADER_BYTES).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt((36L + pcmDataSize).toInt())
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk size
            putShort(1.toShort()) // AudioFormat = 1 (PCM)
            putShort(CHANNELS.toShort())
            putInt(SAMPLE_RATE)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(BITS_PER_SAMPLE.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(pcmDataSize.toInt())
        }.array()

        RandomAccessFile(file, "rw").use { raf ->
            raf.seek(0)
            raf.write(header)
        }
    }

    private fun releaseRecorderLocked() {
        try {
            audioRecord?.release()
        } catch (_: Exception) {
        }
        audioRecord = null
        workerThread = null
        workerLatch = null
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
