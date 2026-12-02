package com.assistme.companion.voice.intent

import com.assistme.companion.voice.actions.ActionRegistry
import com.assistme.companion.voice.models.AssistanceMode
import com.assistme.companion.voice.models.DeviceAction
import com.assistme.companion.voice.models.DeviceSetting
import com.assistme.companion.voice.models.VoiceCommand

/**
 * Validates every parsed [VoiceCommand] against the local Kotlin [ActionRegistry] allowlist
 * before any Android controller is allowed to run.
 */
object IntentValidator {

    private val ALLOWED_INTENTS = setOf(
        "CONTROL_DEVICE_SETTING",
        "CLARIFICATION_NEEDED",
        "UNSUPPORTED_REQUEST"
    )
    private val ALLOWED_AMOUNTS = setOf("SMALL", "MODERATE", "LARGE")
    private const val MIN_ACTION_CONFIDENCE = 0.40

    sealed class ValidationResult {
        data class ValidExecute(
            val command: VoiceCommand,
            val actionId: ActionRegistry.ActionId
        ) : ValidationResult()

        data class ValidGuide(
            val command: VoiceCommand,
            val actionId: ActionRegistry.ActionId
        ) : ValidationResult()

        data class NeedsClarification(
            val command: VoiceCommand,
            val questionMl: String
        ) : ValidationResult()

        data class Rejected(
            val code: String,
            val messageMl: String
        ) : ValidationResult()
    }

    fun validate(command: VoiceCommand): ValidationResult {
        if (command.intent !in ALLOWED_INTENTS) {
            return ValidationResult.Rejected(
                code = "DISALLOWED_INTENT",
                messageMl = "ഈ നിർദ്ദേശം പ്രവർത്തിപ്പിക്കാൻ അനുവാദമില്ല."
            )
        }

        if (command.mode == AssistanceMode.CLARIFY || command.intent == "CLARIFICATION_NEEDED") {
            val prompt = command.clarificationMl
                ?: command.responseMl.takeIf { it.isNotBlank() }
                ?: "ക്ഷമിക്കണം, എന്താണ് ചെയ്യേണ്ടതെന്ന് വ്യക്തമാക്കാമോ?"
            return ValidationResult.NeedsClarification(command, prompt)
        }

        if (command.intent == "UNSUPPORTED_REQUEST" ||
            command.setting == DeviceSetting.UNKNOWN ||
            command.action == DeviceAction.UNKNOWN
        ) {
            return ValidationResult.Rejected(
                code = "UNSUPPORTED_OPERATION",
                messageMl = "ക്ഷമിക്കണം, ഈ സൗകര്യം ഇപ്പോൾ പിന്തുണയ്ക്കുന്നില്ല."
            )
        }

        if (command.confidence < MIN_ACTION_CONFIDENCE) {
            return ValidationResult.NeedsClarification(
                command = command,
                questionMl = "ക്ഷമിക്കണം, വ്യക്തമായില്ല. ദയവായി ഒരിക്കൽ കൂടി പറയാമോ?"
            )
        }

        val amount = command.parameters.amount
        if (amount != null && amount !in ALLOWED_AMOUNTS) {
            return ValidationResult.Rejected(
                code = "INVALID_AMOUNT_PARAMETER",
                messageMl = "അളവ് ശരിയല്ല. ദയവായി വീണ്ടും പറയൂ."
            )
        }

        val value = command.parameters.value
        if (value != null && value !in 0..100) {
            return ValidationResult.Rejected(
                code = "OUT_OF_RANGE_VALUE",
                messageMl = "മൂല്യം 0 മുതൽ 100 വരെ ആയിരിക്കണം."
            )
        }

        val resolvedAction = ActionRegistry.resolve(command.setting, command.mode, command.action)
            ?: return ValidationResult.Rejected(
                code = "UNSUPPORTED_ACTION",
                messageMl = "ക്ഷമിക്കണം, ഈ ക്രമീകരണം മാറ്റാൻ കഴിയില്ല."
            )

        if (!ActionRegistry.isAllowed(resolvedAction)) {
            return ValidationResult.Rejected(
                code = "UNREGISTERED_ACTION",
                messageMl = "ഈ പ്രവർത്തനം അനുവദനീയമല്ല."
            )
        }

        // If backend sent an explicit action_id, verify it strictly matches our resolved allowlist entry.
        val incomingActionId = ActionRegistry.fromName(command.actionId)
        if (command.actionId != null && incomingActionId != resolvedAction) {
            return ValidationResult.Rejected(
                code = "ACTION_MISMATCH",
                messageMl = "കമാൻഡ് പരിശോധനയിൽ പൊരുത്തക്കേട് കണ്ടെത്തി."
            )
        }

        return when (command.mode) {
            AssistanceMode.EXECUTE -> ValidationResult.ValidExecute(command, resolvedAction)
            AssistanceMode.GUIDE -> ValidationResult.ValidGuide(command, resolvedAction)
            AssistanceMode.CLARIFY -> ValidationResult.NeedsClarification(
                command,
                command.clarificationMl ?: "ദയവായി വ്യക്തമാക്കാമോ?"
            )
        }
    }
}
