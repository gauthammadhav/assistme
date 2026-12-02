package com.assistme.companion.voice.models

/**
 * Explicit Voice Assistant session lifecycle states preventing conflicting operations
 * such as overlapping recording and playback or executing cancelled sessions.
 */
enum class VoiceState {
    IDLE,
    RECORDING,
    PROCESSING_AUDIO,
    TRANSCRIBING,
    UNDERSTANDING_INTENT,
    VALIDATING_COMMAND,
    AWAITING_CONFIRMATION,
    EXECUTING_ACTION,
    VERIFYING_ACTION,
    AWAITING_SYSTEM_CONFIRMATION,
    AWAITING_USER_GUIDANCE,
    GENERATING_RESPONSE,
    PLAYING_RESPONSE,
    ERROR,
    CANCELLED;

    fun canTransitionTo(next: VoiceState): Boolean {
        if (this == next) return true
        if (next == CANCELLED || next == ERROR) {
            return this != IDLE
        }
        return when (this) {
            IDLE -> next == RECORDING || next == GENERATING_RESPONSE || next == PLAYING_RESPONSE
            RECORDING -> next == PROCESSING_AUDIO
            PROCESSING_AUDIO -> next == TRANSCRIBING || next == IDLE
            TRANSCRIBING -> next == UNDERSTANDING_INTENT || next == GENERATING_RESPONSE
            UNDERSTANDING_INTENT -> next == VALIDATING_COMMAND || next == AWAITING_CONFIRMATION || next == GENERATING_RESPONSE
            VALIDATING_COMMAND -> next == EXECUTING_ACTION || next == AWAITING_USER_GUIDANCE || next == AWAITING_CONFIRMATION || next == GENERATING_RESPONSE
            AWAITING_CONFIRMATION -> next == RECORDING || next == EXECUTING_ACTION || next == GENERATING_RESPONSE || next == IDLE
            EXECUTING_ACTION -> next == VERIFYING_ACTION || next == AWAITING_SYSTEM_CONFIRMATION || next == GENERATING_RESPONSE
            VERIFYING_ACTION -> next == GENERATING_RESPONSE || next == IDLE
            AWAITING_SYSTEM_CONFIRMATION -> next == VERIFYING_ACTION || next == GENERATING_RESPONSE || next == IDLE
            AWAITING_USER_GUIDANCE -> next == VERIFYING_ACTION || next == GENERATING_RESPONSE || next == IDLE
            GENERATING_RESPONSE -> next == PLAYING_RESPONSE || next == IDLE
            PLAYING_RESPONSE -> next == IDLE || next == RECORDING
            ERROR -> next == IDLE || next == RECORDING
            CANCELLED -> next == IDLE
        }
    }
}

data class VoiceSessionSnapshot(
    val state: VoiceState,
    val sessionId: String?,
    val isRecording: Boolean,
    val isPlaying: Boolean,
    val errorCode: String? = null,
    val errorMessageMl: String? = null
)
