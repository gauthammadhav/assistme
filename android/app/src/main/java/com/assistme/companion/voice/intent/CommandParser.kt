package com.assistme.companion.voice.intent

import com.assistme.companion.voice.models.AssistanceMode
import com.assistme.companion.voice.models.CommandParameters
import com.assistme.companion.voice.models.DeviceAction
import com.assistme.companion.voice.models.DeviceSetting
import com.assistme.companion.voice.models.VoiceCommand
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.ReadableType
import java.util.UUID

/**
 * Parses structured command maps received from the React Native / backend layer into [VoiceCommand].
 */
object CommandParser {

    fun parse(map: ReadableMap): VoiceCommand? {
        val intentName = map.getString("intent")?.trim()
        if (intentName.isNullOrEmpty()) return null

        val setting = parseEnum(map.getString("setting"), DeviceSetting.UNKNOWN)
        val mode = parseEnum(map.getString("mode"), AssistanceMode.CLARIFY)
        val action = parseEnum(map.getString("action"), DeviceAction.UNKNOWN)

        val paramsMap = if (map.hasKey("parameters") && map.getType("parameters") == ReadableType.Map) {
            map.getMap("parameters")
        } else {
            null
        }

        val amount = paramsMap?.getString("amount")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val value = if (paramsMap != null && paramsMap.hasKey("value") && paramsMap.getType("value") == ReadableType.Number) {
            paramsMap.getInt("value")
        } else {
            null
        }
        val target = paramsMap?.getString("target")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val interaction = paramsMap?.getString("interaction")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }

        val confidence = if (map.hasKey("confidence") && map.getType("confidence") == ReadableType.Number) {
            map.getDouble("confidence").coerceIn(0.0, 1.0)
        } else {
            0.0
        }

        val requiresConfirmation =
            map.hasKey("requires_confirmation") &&
                map.getType("requires_confirmation") == ReadableType.Boolean &&
                map.getBoolean("requires_confirmation")

        val commandId = map.getString("command_id")?.trim()?.takeIf { it.isNotEmpty() }
            ?: UUID.randomUUID().toString()

        return VoiceCommand(
            commandId = commandId,
            transcript = map.getString("transcript")?.trim().orEmpty(),
            language = map.getString("language")?.trim()?.takeIf { it.isNotEmpty() } ?: "ml-IN",
            intent = intentName,
            setting = setting,
            mode = mode,
            action = action,
            actionId = map.getString("action_id")?.trim()?.uppercase()?.takeIf { it.isNotEmpty() },
            parameters = CommandParameters(
                amount = amount,
                value = value,
                target = target,
                interaction = interaction
            ),
            confidence = confidence,
            requiresConfirmation = requiresConfirmation,
            clarificationMl = map.getString("clarification_ml")?.trim()?.takeIf { it.isNotEmpty() },
            responseMl = map.getString("response_ml")?.trim().orEmpty()
        )
    }

    private inline fun <reified T : Enum<T>> parseEnum(raw: String?, fallback: T): T {
        if (raw.isNullOrBlank()) return fallback
        return try {
            enumValueOf<T>(raw.trim().uppercase())
        } catch (_: IllegalArgumentException) {
            fallback
        }
    }
}
