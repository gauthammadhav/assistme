package com.assistme.companion.voice.models

import com.assistme.companion.voice.guidance.GuidanceRequest

/**
 * Combined outcome returned across the React Native bridge after command validation & dispatch.
 */
data class VoiceResult(
    val commandId: String,
    val mode: AssistanceMode,
    val actionResult: ActionResult,
    val guidanceRequest: GuidanceRequest? = null
)
