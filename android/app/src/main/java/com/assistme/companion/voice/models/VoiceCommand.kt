package com.assistme.companion.voice.models

enum class DeviceSetting {
    BRIGHTNESS,
    MEDIA_VOLUME,
    WIFI,
    BLUETOOTH,
    MOBILE_DATA,
    DISPLAY_SETTINGS,
    SOUND_SETTINGS,
    UNKNOWN
}

enum class AssistanceMode {
    EXECUTE,
    GUIDE,
    CLARIFY
}

enum class DeviceAction {
    INCREASE,
    DECREASE,
    ENABLE,
    DISABLE,
    SET_VALUE,
    OPEN_SETTINGS,
    UNKNOWN
}

data class CommandParameters(
    val amount: String? = null,
    val value: Int? = null,
    val target: String? = null,
    val interaction: String? = null
)

/**
 * Canonical structured voice command received from the intent engine and validated in Kotlin.
 */
data class VoiceCommand(
    val commandId: String,
    val transcript: String,
    val language: String,
    val intent: String,
    val setting: DeviceSetting,
    val mode: AssistanceMode,
    val action: DeviceAction,
    val actionId: String?,
    val parameters: CommandParameters,
    val confidence: Double,
    val requiresConfirmation: Boolean,
    val clarificationMl: String?,
    val responseMl: String
)
