package com.assistme.companion.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.assistme.companion.voice.models.VoiceSessionSnapshot
import com.assistme.companion.voice.models.VoiceState
import java.util.UUID
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Coordinates the single active Voice Assistant session and enforces valid state transitions.
 * Prevents simultaneous recording/playback, orphaned microphone streams, and stale cancelled runs.
 */
class VoiceSessionManager(context: Context) {

    companion object {
        private const val TAG = "AssistMeVoice"
    }

    interface Listener {
        fun onVoiceStateChanged(snapshot: VoiceSessionSnapshot)
        fun onRecordingAutoStopped(sessionId: String, result: AudioRecorder.StopResult)
    }

    private val recorder = AudioRecorder(context.applicationContext)
    private val player = AudioPlayer(context.applicationContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArraySet<Listener>()
    private val lock = Any()

    private var state: VoiceState = VoiceState.IDLE
    private var activeSessionId: String? = null
    private var lastErrorCode: String? = null
    private var lastErrorMessageMl: String? = null

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }

    fun hasMicrophonePermission(): Boolean = recorder.hasPermission()

    fun getSnapshot(): VoiceSessionSnapshot {
        synchronized(lock) {
            return VoiceSessionSnapshot(
                state = state,
                sessionId = activeSessionId,
                isRecording = recorder.isRecording(),
                isPlaying = player.isPlaying(),
                errorCode = lastErrorCode,
                errorMessageMl = lastErrorMessageMl
            )
        }
    }

    fun startRecording(maxDurationMs: Long = AudioRecorder.DEFAULT_MAX_DURATION_MS): StartOutcome {
        synchronized(lock) {
            if (recorder.isRecording() || state == VoiceState.RECORDING) {
                return StartOutcome.Failure(
                    code = "ALREADY_RECORDING",
                    messageMl = "ഇപ്പോൾ തന്നെ റെക്കോർഡിംഗ് നടക്കുകയാണ്."
                )
            }

            if (state != VoiceState.IDLE &&
                state != VoiceState.PLAYING_RESPONSE &&
                state != VoiceState.ERROR &&
                state != VoiceState.AWAITING_CONFIRMATION &&
                state != VoiceState.CANCELLED
            ) {
                return StartOutcome.Failure(
                    code = "SESSION_BUSY",
                    messageMl = "ദയവായി നിലവിലെ പ്രവർത്തനം തീരുന്നതുവരെ കാത്തിരിക്കൂ."
                )
            }

            // Never allow playback and recording to overlap.
            if (player.isPlaying()) {
                player.stop()
            }

            if (state == VoiceState.CANCELLED) {
                state = VoiceState.IDLE
            }

            val sessionId = UUID.randomUUID().toString()
            val startResult = recorder.start(maxDurationMs) {
                handleAutoStop(sessionId)
            }

            return when (startResult) {
                is AudioRecorder.StartResult.Started -> {
                    activeSessionId = sessionId
                    state = VoiceState.RECORDING
                    lastErrorCode = null
                    lastErrorMessageMl = null
                    val snap = buildSnapshotLocked()
                    notifyStateChanged(snap)
                    StartOutcome.Success(sessionId, snap)
                }

                is AudioRecorder.StartResult.Failed -> {
                    activeSessionId = null
                    state = VoiceState.ERROR
                    lastErrorCode = startResult.code
                    lastErrorMessageMl = startResult.messageMl
                    val snap = buildSnapshotLocked()
                    notifyStateChanged(snap)
                    StartOutcome.Failure(startResult.code, startResult.messageMl)
                }
            }
        }
    }

    fun stopRecording(): StopOutcome {
        val currentSession: String
        synchronized(lock) {
            if (state != VoiceState.RECORDING || !recorder.isRecording()) {
                return StopOutcome.Failure(
                    code = "NOT_RECORDING",
                    messageMl = "റെക്കോർഡിംഗ് നടക്കുന്നില്ല."
                )
            }
            currentSession = activeSessionId ?: UUID.randomUUID().toString()
            state = VoiceState.PROCESSING_AUDIO
            notifyStateChanged(buildSnapshotLocked())
        }

        return finalizeRecording(currentSession)
    }

    private fun handleAutoStop(sessionId: String) {
        synchronized(lock) {
            if (activeSessionId != sessionId || state != VoiceState.RECORDING) {
                return
            }
            state = VoiceState.PROCESSING_AUDIO
            notifyStateChanged(buildSnapshotLocked())
        }

        val outcome = finalizeRecording(sessionId)
        val stopResult = when (outcome) {
            is StopOutcome.Success -> AudioRecorder.StopResult.Recorded(
                filePath = outcome.filePath,
                durationMs = outcome.durationMs,
                byteSize = outcome.byteSize
            )
            is StopOutcome.Failure -> AudioRecorder.StopResult.Failed(
                code = outcome.code,
                messageMl = outcome.messageMl
            )
        }
        mainHandler.post {
            for (listener in listeners) {
                listener.onRecordingAutoStopped(sessionId, stopResult)
            }
        }
    }

    private fun finalizeRecording(sessionId: String): StopOutcome {
        val result = recorder.stop()
        synchronized(lock) {
            if (activeSessionId != sessionId || state == VoiceState.CANCELLED) {
                if (result is AudioRecorder.StopResult.Recorded) {
                    recorder.cleanupFile(result.filePath)
                }
                return StopOutcome.Failure(
                    code = "SESSION_CANCELLED",
                    messageMl = "വോയ്സ് സെഷൻ റദ്ദാക്കി."
                )
            }

            return when (result) {
                is AudioRecorder.StopResult.Recorded -> {
                    state = VoiceState.TRANSCRIBING
                    lastErrorCode = null
                    lastErrorMessageMl = null
                    notifyStateChanged(buildSnapshotLocked())
                    StopOutcome.Success(
                        sessionId = sessionId,
                        filePath = result.filePath,
                        durationMs = result.durationMs,
                        byteSize = result.byteSize,
                        mimeType = result.mimeType
                    )
                }

                is AudioRecorder.StopResult.Failed -> {
                    state = VoiceState.ERROR
                    lastErrorCode = result.code
                    lastErrorMessageMl = result.messageMl
                    notifyStateChanged(buildSnapshotLocked())
                    StopOutcome.Failure(result.code, result.messageMl)
                }
            }
        }
    }

    fun transitionState(
        nextState: VoiceState,
        sessionId: String? = null,
        errorCode: String? = null,
        errorMessageMl: String? = null
    ): Boolean {
        synchronized(lock) {
            if (sessionId != null && activeSessionId != null && sessionId != activeSessionId) {
                Log.w(TAG, "Ignoring transition to $nextState for stale session=$sessionId")
                return false
            }
            if (!state.canTransitionTo(nextState)) {
                Log.w(TAG, "Blocked invalid state transition: $state -> $nextState")
                return false
            }

            if (nextState == VoiceState.IDLE) {
                activeSessionId = null
                lastErrorCode = null
                lastErrorMessageMl = null
            } else if (nextState == VoiceState.ERROR) {
                lastErrorCode = errorCode
                lastErrorMessageMl = errorMessageMl
            } else {
                lastErrorCode = null
                lastErrorMessageMl = null
            }

            state = nextState
            notifyStateChanged(buildSnapshotLocked())
            return true
        }
    }

    fun playBase64Audio(
        base64Audio: String,
        format: String = "wav",
        sessionId: String? = null,
        onComplete: (success: Boolean, errorMessage: String?) -> Unit
    ) {
        synchronized(lock) {
            if (recorder.isRecording() || state == VoiceState.RECORDING) {
                onComplete(false, "Cannot play audio while recording is active")
                return
            }
            if (sessionId != null && activeSessionId != null && sessionId != activeSessionId) {
                onComplete(false, "Stale or cancelled voice session")
                return
            }
            if (state == VoiceState.CANCELLED) {
                onComplete(false, "Voice session was cancelled")
                return
            }
            state = VoiceState.PLAYING_RESPONSE
            notifyStateChanged(buildSnapshotLocked())
        }

        player.playBase64(base64Audio, format) { ok, err ->
            synchronized(lock) {
                if (state == VoiceState.PLAYING_RESPONSE) {
                    state = VoiceState.IDLE
                    activeSessionId = null
                    notifyStateChanged(buildSnapshotLocked())
                }
            }
            onComplete(ok, err)
        }
    }

    fun stopPlayback() {
        player.stop()
        synchronized(lock) {
            if (state == VoiceState.PLAYING_RESPONSE) {
                state = VoiceState.IDLE
                activeSessionId = null
                notifyStateChanged(buildSnapshotLocked())
            }
        }
    }

    fun cancelSession() {
        synchronized(lock) {
            if (state != VoiceState.IDLE) {
                state = VoiceState.CANCELLED
                notifyStateChanged(buildSnapshotLocked())
            }
        }
        recorder.cancel()
        player.stop()
        synchronized(lock) {
            activeSessionId = null
            lastErrorCode = null
            lastErrorMessageMl = null
            state = VoiceState.IDLE
            notifyStateChanged(buildSnapshotLocked())
        }
    }

    fun cleanupTempAudio(filePath: String?) {
        recorder.cleanupFile(filePath)
    }

    fun release() {
        cancelSession()
        listeners.clear()
    }

    private fun buildSnapshotLocked(): VoiceSessionSnapshot {
        return VoiceSessionSnapshot(
            state = state,
            sessionId = activeSessionId,
            isRecording = recorder.isRecording(),
            isPlaying = player.isPlaying(),
            errorCode = lastErrorCode,
            errorMessageMl = lastErrorMessageMl
        )
    }

    private fun notifyStateChanged(snapshot: VoiceSessionSnapshot) {
        mainHandler.post {
            for (listener in listeners) {
                listener.onVoiceStateChanged(snapshot)
            }
        }
    }

    sealed class StartOutcome {
        data class Success(val sessionId: String, val snapshot: VoiceSessionSnapshot) : StartOutcome()
        data class Failure(val code: String, val messageMl: String) : StartOutcome()
    }

    sealed class StopOutcome {
        data class Success(
            val sessionId: String,
            val filePath: String,
            val durationMs: Long,
            val byteSize: Long,
            val mimeType: String
        ) : StopOutcome()

        data class Failure(val code: String, val messageMl: String) : StopOutcome()
    }
}
