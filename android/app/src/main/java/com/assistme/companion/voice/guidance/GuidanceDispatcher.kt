package com.assistme.companion.voice.guidance

import android.util.Log
import com.assistme.companion.voice.actions.ActionRegistry
import com.assistme.companion.voice.models.ActionResult
import com.assistme.companion.voice.models.ActionStatus
import com.assistme.companion.voice.models.ExecutionType
import com.assistme.companion.voice.models.VoiceCommand
import java.util.UUID

/**
 * Builds validated [GuidanceRequest] payloads for GUIDE voice commands and provides
 * an integration interface for the existing animated-hand guidance system.
 *
 * Visual slider detection and animated hand positioning are intentionally deferred
 * to the dedicated visual-guidance phase; no screen coordinates are invented here.
 */
class GuidanceDispatcher(
    private var renderer: GuidanceRenderer? = null
) {

    companion object {
        private const val TAG = "AssistMeVoice"

        @Volatile
        var sharedCoordinator: VoiceGuidanceCoordinator? = null
            private set

        @Volatile
        var sharedOutcomeListener: VoiceGuidanceCoordinator.OutcomeListener? = null
            set(value) {
                field = value
                sharedCoordinator?.outcomeListener = value
            }

        fun registerCoordinator(coordinator: VoiceGuidanceCoordinator?) {
            sharedCoordinator = coordinator
            coordinator?.outcomeListener = sharedOutcomeListener
        }
    }

    interface GuidanceRenderer {
        fun canRender(): Boolean
        fun render(request: GuidanceRequest): Boolean
    }

    data class GuidanceDispatchResult(
        val guidanceRequest: GuidanceRequest,
        val actionResult: ActionResult,
        val dispatchedToOverlay: Boolean
    )

    fun setRenderer(guidanceRenderer: GuidanceRenderer?) {
        renderer = guidanceRenderer
    }

    fun buildRequest(
        command: VoiceCommand,
        actionId: ActionRegistry.ActionId
    ): GuidanceRequest {
        val guidanceId = UUID.randomUUID().toString()
        return when (actionId) {
            ActionRegistry.ActionId.GUIDE_BRIGHTNESS_DECREASE -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = "BRIGHTNESS",
                action = "DECREASE",
                targetElement = "BRIGHTNESS_SLIDER",
                targetApplication = "ANDROID_SYSTEM_UI",
                expectedInteraction = ExpectedInteraction(type = "DRAG", direction = "LEFT"),
                verification = GuidanceVerification(
                    type = "SETTING_VALUE_CHANGE",
                    setting = "BRIGHTNESS",
                    expected = "DECREASE"
                ),
                instructionMl = "ബ്രൈറ്റ്നസ് സ്ലൈഡർ ഇടത്തോട്ട് നീക്കൂ."
            )

            ActionRegistry.ActionId.GUIDE_BRIGHTNESS_INCREASE -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = "BRIGHTNESS",
                action = "INCREASE",
                targetElement = "BRIGHTNESS_SLIDER",
                targetApplication = "ANDROID_SYSTEM_UI",
                expectedInteraction = ExpectedInteraction(type = "DRAG", direction = "RIGHT"),
                verification = GuidanceVerification(
                    type = "SETTING_VALUE_CHANGE",
                    setting = "BRIGHTNESS",
                    expected = "INCREASE"
                ),
                instructionMl = "ബ്രൈറ്റ്നസ് സ്ലൈഡർ വലത്തോട്ട് നീക്കൂ."
            )

            ActionRegistry.ActionId.GUIDE_VOLUME_DECREASE -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = "MEDIA_VOLUME",
                action = "DECREASE",
                targetElement = "VOLUME_SLIDER",
                targetApplication = "ANDROID_SYSTEM_UI",
                expectedInteraction = ExpectedInteraction(type = "DRAG", direction = "LEFT"),
                verification = GuidanceVerification(
                    type = "SETTING_VALUE_CHANGE",
                    setting = "MEDIA_VOLUME",
                    expected = "DECREASE"
                ),
                instructionMl = "വോളിയം സ്ലൈഡർ ഇടത്തോട്ട് നീക്കൂ."
            )

            ActionRegistry.ActionId.GUIDE_VOLUME_INCREASE -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = "MEDIA_VOLUME",
                action = "INCREASE",
                targetElement = "VOLUME_SLIDER",
                targetApplication = "ANDROID_SYSTEM_UI",
                expectedInteraction = ExpectedInteraction(type = "DRAG", direction = "RIGHT"),
                verification = GuidanceVerification(
                    type = "SETTING_VALUE_CHANGE",
                    setting = "MEDIA_VOLUME",
                    expected = "INCREASE"
                ),
                instructionMl = "വോളിയം സ്ലൈഡർ വലത്തോട്ട് നീക്കൂ."
            )

            ActionRegistry.ActionId.GUIDE_WIFI_ENABLE -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = "WIFI",
                action = "ENABLE",
                targetElement = "WIFI_TOGGLE",
                targetApplication = "ANDROID_SETTINGS",
                expectedInteraction = ExpectedInteraction(type = "TAP", direction = null),
                verification = GuidanceVerification(
                    type = "SETTING_STATE_CHANGE",
                    setting = "WIFI",
                    expected = "ENABLE"
                ),
                instructionMl = "വൈഫൈ സ്വിച്ച് ടാപ്പ് ചെയ്ത് ഓൺ ആക്കൂ."
            )

            ActionRegistry.ActionId.GUIDE_WIFI_DISABLE -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = "WIFI",
                action = "DISABLE",
                targetElement = "WIFI_TOGGLE",
                targetApplication = "ANDROID_SETTINGS",
                expectedInteraction = ExpectedInteraction(type = "TAP", direction = null),
                verification = GuidanceVerification(
                    type = "SETTING_STATE_CHANGE",
                    setting = "WIFI",
                    expected = "DISABLE"
                ),
                instructionMl = "വൈഫൈ സ്വിച്ച് ടാപ്പ് ചെയ്ത് ഓഫ് ആക്കൂ."
            )

            ActionRegistry.ActionId.GUIDE_BLUETOOTH_ENABLE -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = "BLUETOOTH",
                action = "ENABLE",
                targetElement = "BLUETOOTH_TOGGLE",
                targetApplication = "ANDROID_SETTINGS",
                expectedInteraction = ExpectedInteraction(type = "TAP", direction = null),
                verification = GuidanceVerification(
                    type = "SETTING_STATE_CHANGE",
                    setting = "BLUETOOTH",
                    expected = "ENABLE"
                ),
                instructionMl = "ബ്ലൂടൂത്ത് സ്വിച്ച് ടാപ്പ് ചെയ്ത് ഓൺ ആക്കൂ."
            )

            ActionRegistry.ActionId.GUIDE_BLUETOOTH_DISABLE -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = "BLUETOOTH",
                action = "DISABLE",
                targetElement = "BLUETOOTH_TOGGLE",
                targetApplication = "ANDROID_SETTINGS",
                expectedInteraction = ExpectedInteraction(type = "TAP", direction = null),
                verification = GuidanceVerification(
                    type = "SETTING_STATE_CHANGE",
                    setting = "BLUETOOTH",
                    expected = "DISABLE"
                ),
                instructionMl = "ബ്ലൂടൂത്ത് സ്വിച്ച് ടാപ്പ് ചെയ്ത് ഓഫ് ആക്കൂ."
            )

            else -> GuidanceRequest(
                guidanceId = guidanceId,
                setting = command.setting.name,
                action = command.action.name,
                targetElement = command.parameters.target ?: "NONE",
                targetApplication = "ANDROID_SETTINGS",
                expectedInteraction = ExpectedInteraction(
                    type = command.parameters.interaction ?: "NONE",
                    direction = null
                ),
                verification = GuidanceVerification(
                    type = "UI_NAVIGATION",
                    setting = command.setting.name,
                    expected = command.action.name
                ),
                instructionMl = command.responseMl.ifBlank {
                    "സ്ക്രീനിലെ നിർദ്ദേശം പിന്തുടരൂ."
                }
            )
        }
    }

    fun dispatch(
        command: VoiceCommand,
        actionId: ActionRegistry.ActionId
    ): GuidanceDispatchResult {
        val request = buildRequest(command, actionId)
        val activeRenderer = renderer ?: sharedCoordinator
        if (activeRenderer == null) {
            Log.i(TAG, "GUIDANCE_REQUIRES_ACCESSIBILITY | id=${request.guidanceId}")
            return GuidanceDispatchResult(
                guidanceRequest = request,
                actionResult = ActionResult(
                    commandId = command.commandId,
                    status = ActionStatus.PERMISSION_REQUIRED,
                    action = actionId.name,
                    executionType = ExecutionType.GUIDANCE,
                    verified = false,
                    messageMl = "കൈ കൊണ്ട് സ്ക്രീനിൽ കാണിച്ചു തരാൻ Screen Helper Access ഓൺ ആക്കണം.",
                    missingPermission = "ACCESSIBILITY_SERVICE"
                ),
                dispatchedToOverlay = false
            )
        }

        val dispatched = if (activeRenderer.canRender()) {
            activeRenderer.render(request)
        } else {
            false
        }

        Log.i(
            TAG,
            "GUIDANCE_REQUEST | id=${request.guidanceId} | action=${actionId.name} | " +
                "target=${request.targetElement} | interaction=${request.expectedInteraction.type}:" +
                "${request.expectedInteraction.direction} | overlayDispatched=$dispatched"
        )

        val messageMl = if (command.responseMl.isNotBlank()) {
            "${command.responseMl} ${request.instructionMl}".trim()
        } else {
            request.instructionMl
        }

        return GuidanceDispatchResult(
            guidanceRequest = request,
            actionResult = ActionResult(
                commandId = command.commandId,
                status = ActionStatus.REQUIRES_USER_ACTION,
                action = actionId.name,
                executionType = ExecutionType.GUIDANCE,
                verified = false,
                messageMl = messageMl
            ),
            dispatchedToOverlay = dispatched
        )
    }
}
