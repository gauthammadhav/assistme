package com.assistme.companion.voice

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import com.assistme.companion.voice.actions.DeviceActionDispatcher
import com.assistme.companion.voice.guidance.GuidanceDispatcher
import com.assistme.companion.voice.guidance.GuidanceRequest
import com.assistme.companion.voice.guidance.VoiceGuidanceCoordinator
import com.assistme.companion.voice.intent.CommandParser
import com.assistme.companion.voice.intent.IntentValidator
import com.assistme.companion.voice.models.ActionResult
import com.assistme.companion.voice.models.ActionStatus
import com.assistme.companion.voice.models.ExecutionType
import com.assistme.companion.voice.models.VoiceSessionSnapshot
import com.assistme.companion.voice.models.VoiceState
import com.facebook.react.bridge.Arguments
import com.facebook.react.bridge.LifecycleEventListener
import com.facebook.react.bridge.Promise
import com.facebook.react.bridge.ReactApplicationContext
import com.facebook.react.bridge.ReactContextBaseJavaModule
import com.facebook.react.bridge.ReactMethod
import com.facebook.react.bridge.ReadableMap
import com.facebook.react.bridge.WritableMap
import com.facebook.react.modules.core.DeviceEventManagerModule
import com.facebook.react.modules.core.PermissionAwareActivity
import com.facebook.react.modules.core.PermissionListener
import java.util.concurrent.Executors

/**
 * Isolated React Native bridge module for the Malayalam Voice Assistant.
 * Leaves Call Assistant, Message Intelligence, and AssistAccessibilityService untouched.
 */
class VoiceAssistantModule(
    private val reactContext: ReactApplicationContext
) : ReactContextBaseJavaModule(reactContext),
    VoiceSessionManager.Listener,
    VoiceGuidanceCoordinator.OutcomeListener,
    LifecycleEventListener,
    PermissionListener {

    companion object {
        const val NAME = "VoiceAssistantModule"
        private const val EVENT_VOICE_STATE_CHANGED = "VoiceSessionStateChanged"
        private const val EVENT_RECORDING_AUTO_STOPPED = "VoiceRecordingAutoStopped"
        private const val EVENT_GUIDANCE_COMPLETED = "VoiceGuidanceCompleted"
        private const val REQ_CODE_RECORD_AUDIO = 4201
        private const val REQ_CODE_BLUETOOTH_CONNECT = 4202
    }

    private val sessionManager = VoiceSessionManager(reactContext)
    private val actionDispatcher = DeviceActionDispatcher(reactContext)
    private val guidanceDispatcher = GuidanceDispatcher()
    private val uploadExecutor = Executors.newCachedThreadPool()
    private var pendingMicPermissionPromise: Promise? = null
    private var pendingBluetoothPermissionPromise: Promise? = null

    init {
        sessionManager.addListener(this)
        GuidanceDispatcher.sharedOutcomeListener = this
        reactContext.addLifecycleEventListener(this)
    }

    override fun getName(): String = NAME

    override fun invalidate() {
        reactContext.removeLifecycleEventListener(this)
        if (GuidanceDispatcher.sharedOutcomeListener === this) {
            GuidanceDispatcher.sharedOutcomeListener = null
        }
        sessionManager.removeListener(this)
        sessionManager.release()
        uploadExecutor.shutdownNow()
        super.invalidate()
    }

    @ReactMethod
    fun addListener(eventName: String) {
        // Required by React Native NativeEventEmitter
    }

    @ReactMethod
    fun removeListeners(count: Int) {
        // Required by React Native NativeEventEmitter
    }

    @ReactMethod
    fun getVoiceState(promise: Promise) {
        promise.resolve(snapshotToMap(sessionManager.getSnapshot()))
    }

    @ReactMethod
    fun hasMicrophonePermission(promise: Promise) {
        promise.resolve(sessionManager.hasMicrophonePermission())
    }

    @ReactMethod
    fun requestMicrophonePermission(promise: Promise) {
        if (sessionManager.hasMicrophonePermission()) {
            promise.resolve(true)
            return
        }

        val activity = reactContext.currentActivity as? PermissionAwareActivity
        if (activity == null) {
            promise.resolve(false)
            return
        }

        pendingMicPermissionPromise?.resolve(false)
        pendingMicPermissionPromise = promise
        activity.requestPermissions(
            arrayOf(Manifest.permission.RECORD_AUDIO),
            REQ_CODE_RECORD_AUDIO,
            this
        )
    }

    @ReactMethod
    fun startRecording(maxDurationMs: Int, promise: Promise) {
        val duration = if (maxDurationMs > 0) maxDurationMs.toLong() else AudioRecorder.DEFAULT_MAX_DURATION_MS
        when (val outcome = sessionManager.startRecording(duration)) {
            is VoiceSessionManager.StartOutcome.Success -> {
                promise.resolve(snapshotToMap(outcome.snapshot))
            }
            is VoiceSessionManager.StartOutcome.Failure -> {
                promise.reject(outcome.code, outcome.messageMl)
            }
        }
    }

    @ReactMethod
    fun stopRecording(promise: Promise) {
        when (val outcome = sessionManager.stopRecording()) {
            is VoiceSessionManager.StopOutcome.Success -> {
                val map = Arguments.createMap().apply {
                    putString("sessionId", outcome.sessionId)
                    putString("filePath", outcome.filePath)
                    putDouble("durationMs", outcome.durationMs.toDouble())
                    putDouble("byteSize", outcome.byteSize.toDouble())
                    putString("mimeType", outcome.mimeType)
                }
                promise.resolve(map)
            }
            is VoiceSessionManager.StopOutcome.Failure -> {
                promise.reject(outcome.code, outcome.messageMl)
            }
        }
    }

    @ReactMethod
    fun cancelSession(promise: Promise) {
        sessionManager.cancelSession()
        promise.resolve(snapshotToMap(sessionManager.getSnapshot()))
    }

    @ReactMethod
    fun setSessionState(
        stateName: String,
        sessionId: String?,
        errorCode: String?,
        errorMessageMl: String?,
        promise: Promise
    ) {
        val target = try {
            VoiceState.valueOf(stateName.trim().uppercase())
        } catch (_: IllegalArgumentException) {
            promise.reject("INVALID_STATE", "Unknown voice state: $stateName")
            return
        }
        val accepted = sessionManager.transitionState(
            nextState = target,
            sessionId = sessionId,
            errorCode = errorCode,
            errorMessageMl = errorMessageMl
        )
        promise.resolve(accepted)
    }

    @ReactMethod
    fun playBase64Audio(
        base64Audio: String,
        format: String,
        sessionId: String?,
        promise: Promise
    ) {
        sessionManager.playBase64Audio(
            base64Audio = base64Audio,
            format = format,
            sessionId = sessionId
        ) { ok, err ->
            if (ok) {
                promise.resolve(true)
            } else {
                promise.reject("TTS_PLAYBACK_FAILED", err ?: "Audio playback failed")
            }
        }
    }

    @ReactMethod
    fun stopAudioPlayback(promise: Promise) {
        sessionManager.stopPlayback()
        promise.resolve(snapshotToMap(sessionManager.getSnapshot()))
    }

    @ReactMethod
    fun cleanupTempAudio(filePath: String?, promise: Promise) {
        sessionManager.cleanupTempAudio(filePath)
        promise.resolve(null)
    }

    @ReactMethod
    fun transcribeAudioNative(
        baseUrl: String,
        filePath: String,
        mimeType: String,
        language: String,
        mode: String,
        requestId: String,
        promise: Promise
    ) {
        uploadExecutor.execute {
            when (
                val outcome = AudioUploader.uploadForTranscription(
                    baseUrl = baseUrl,
                    filePath = filePath,
                    mimeType = mimeType,
                    language = language,
                    mode = mode,
                    requestId = requestId
                )
            ) {
                is AudioUploader.UploadOutcome.Success -> {
                    val map = Arguments.createMap().apply {
                        putString("request_id", outcome.requestId)
                        putString("transcript", outcome.transcript)
                        putString("language", outcome.language)
                        putString("mode", outcome.mode)
                        putString("status", outcome.status)
                    }
                    promise.resolve(map)
                }
                is AudioUploader.UploadOutcome.Failure -> {
                    promise.reject(outcome.code, "${outcome.messageMl} (${outcome.detail})")
                }
            }
        }
    }

    @ReactMethod
    fun hasWriteSettingsPermission(promise: Promise) {
        promise.resolve(actionDispatcher.brightnessController.hasWriteSettingsPermission())
    }

    @ReactMethod
    fun openWriteSettingsPermission(promise: Promise) {
        promise.resolve(actionDispatcher.brightnessController.openWriteSettingsScreen())
    }

    @ReactMethod
    fun hasBluetoothPermission(promise: Promise) {
        promise.resolve(actionDispatcher.bluetoothController.hasBluetoothConnectPermission())
    }

    @ReactMethod
    fun requestBluetoothPermission(promise: Promise) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            actionDispatcher.bluetoothController.hasBluetoothConnectPermission()
        ) {
            promise.resolve(true)
            return
        }

        val activity = reactContext.currentActivity as? PermissionAwareActivity
        if (activity == null) {
            promise.resolve(false)
            return
        }

        pendingBluetoothPermissionPromise?.resolve(false)
        pendingBluetoothPermissionPromise = promise
        activity.requestPermissions(
            arrayOf(Manifest.permission.BLUETOOTH_CONNECT),
            REQ_CODE_BLUETOOTH_CONNECT,
            this
        )
    }

    @ReactMethod
    fun executeVoiceCommand(commandMap: ReadableMap, sessionId: String?, promise: Promise) {
        val command = CommandParser.parse(commandMap)
        if (command == null) {
            promise.reject("INVALID_COMMAND", "കമാൻഡ് വായിക്കാൻ കഴിഞ്ഞില്ല.")
            return
        }

        val currentSnap = sessionManager.getSnapshot()
        if (sessionId != null && currentSnap.sessionId != null && currentSnap.sessionId != sessionId) {
            promise.reject("SESSION_CANCELLED", "ഈ വോയ്സ് സെഷൻ റദ്ദാക്കിയിരിക്കുന്നു.")
            return
        }

        sessionManager.transitionState(VoiceState.VALIDATING_COMMAND, sessionId)

        when (val validation = IntentValidator.validate(command)) {
            is IntentValidator.ValidationResult.ValidExecute -> {
                sessionManager.transitionState(VoiceState.EXECUTING_ACTION, sessionId)
                val result = actionDispatcher.dispatchExecute(
                    command = validation.command,
                    actionId = validation.actionId,
                    activity = reactContext.currentActivity
                )
                val nextState = if (result.status == ActionStatus.REQUIRES_USER_ACTION) {
                    VoiceState.AWAITING_SYSTEM_CONFIRMATION
                } else {
                    VoiceState.VERIFYING_ACTION
                }
                sessionManager.transitionState(nextState, sessionId)
                sessionManager.transitionState(VoiceState.GENERATING_RESPONSE, sessionId)
                promise.resolve(buildExecutionResponse(validation.command.mode.name, result))
            }

            is IntentValidator.ValidationResult.ValidGuide -> {
                val dispatchResult = guidanceDispatcher.dispatch(
                    command = validation.command,
                    actionId = validation.actionId
                )
                if (dispatchResult.dispatchedToOverlay) {
                    sessionManager.transitionState(VoiceState.AWAITING_USER_GUIDANCE, sessionId)
                }
                sessionManager.transitionState(VoiceState.GENERATING_RESPONSE, sessionId)
                promise.resolve(
                    buildExecutionResponse(
                        mode = validation.command.mode.name,
                        result = dispatchResult.actionResult,
                        guidanceRequest = dispatchResult.guidanceRequest
                    )
                )
            }

            is IntentValidator.ValidationResult.NeedsClarification -> {
                sessionManager.transitionState(VoiceState.AWAITING_CONFIRMATION, sessionId)
                val result = ActionResult(
                    commandId = validation.command.commandId,
                    status = ActionStatus.REQUIRES_USER_ACTION,
                    action = validation.command.action.name,
                    executionType = ExecutionType.CLARIFICATION,
                    verified = false,
                    messageMl = validation.questionMl
                )
                promise.resolve(buildExecutionResponse(validation.command.mode.name, result))
            }

            is IntentValidator.ValidationResult.Rejected -> {
                sessionManager.transitionState(VoiceState.GENERATING_RESPONSE, sessionId)
                val result = ActionResult(
                    commandId = command.commandId,
                    status = ActionStatus.UNSUPPORTED,
                    action = command.action.name,
                    executionType = ExecutionType.DIRECT,
                    verified = false,
                    messageMl = validation.messageMl
                )
                promise.resolve(buildExecutionResponse(command.mode.name, result))
            }
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<String>,
        grantResults: IntArray
    ): Boolean {
        val granted = grantResults.isNotEmpty() &&
            grantResults[0] == PackageManager.PERMISSION_GRANTED
        return when (requestCode) {
            REQ_CODE_RECORD_AUDIO -> {
                pendingMicPermissionPromise?.resolve(granted)
                pendingMicPermissionPromise = null
                emitEvent(EVENT_VOICE_STATE_CHANGED, snapshotToMap(sessionManager.getSnapshot()))
                true
            }
            REQ_CODE_BLUETOOTH_CONNECT -> {
                pendingBluetoothPermissionPromise?.resolve(granted)
                pendingBluetoothPermissionPromise = null
                true
            }
            else -> false
        }
    }

    override fun onHostResume() {
        // No-op: never auto-start microphone on resume
    }

    override fun onHostPause() {
        // Never leave the microphone active if the user leaves the app
        val snap = sessionManager.getSnapshot()
        if (snap.isRecording || snap.isPlaying) {
            sessionManager.cancelSession()
        }
    }

    override fun onHostDestroy() {
        sessionManager.cancelSession()
    }

    override fun onVoiceStateChanged(snapshot: VoiceSessionSnapshot) {
        emitEvent(EVENT_VOICE_STATE_CHANGED, snapshotToMap(snapshot))
    }

    override fun onGuidanceCompleted(guidanceId: String, verified: Boolean, messageMl: String) {
        if (sessionManager.getSnapshot().state == VoiceState.AWAITING_USER_GUIDANCE) {
            sessionManager.transitionState(VoiceState.IDLE)
        }
        val payload = Arguments.createMap().apply {
            putString("guidance_id", guidanceId)
            putBoolean("verified", verified)
            putString("message_ml", messageMl)
        }
        emitEvent(EVENT_GUIDANCE_COMPLETED, payload)
    }

    override fun onRecordingAutoStopped(sessionId: String, result: AudioRecorder.StopResult) {
        val payload = Arguments.createMap().apply {
            putString("sessionId", sessionId)
            when (result) {
                is AudioRecorder.StopResult.Recorded -> {
                    putBoolean("success", true)
                    putString("filePath", result.filePath)
                    putDouble("durationMs", result.durationMs.toDouble())
                    putDouble("byteSize", result.byteSize.toDouble())
                    putString("mimeType", result.mimeType)
                }
                is AudioRecorder.StopResult.Failed -> {
                    putBoolean("success", false)
                    putString("errorCode", result.code)
                    putString("errorMessageMl", result.messageMl)
                }
            }
        }
        emitEvent(EVENT_RECORDING_AUTO_STOPPED, payload)
    }

    private fun emitEvent(eventName: String, params: WritableMap) {
        if (!reactContext.hasActiveReactInstance()) return
        reactContext
            .getJSModule(DeviceEventManagerModule.RCTDeviceEventEmitter::class.java)
            .emit(eventName, params)
    }

    private fun buildExecutionResponse(
        mode: String,
        result: ActionResult,
        guidanceRequest: GuidanceRequest? = null
    ): WritableMap {
        val actionResultMap = Arguments.createMap().apply {
            putString("command_id", result.commandId)
            putString("status", result.status.name)
            putString("action", result.action)
            putString("execution_type", result.executionType.name)
            putBoolean("verified", result.verified)
            putString("previous_value", result.previousValue)
            putString("current_value", result.currentValue)
            putString("message_ml", result.messageMl)
            putString("missing_permission", result.missingPermission)
        }
        val guidanceMap = guidanceRequest?.let { req ->
            val interactionMap = Arguments.createMap().apply {
                putString("type", req.expectedInteraction.type)
                putString("direction", req.expectedInteraction.direction)
            }
            val verificationMap = Arguments.createMap().apply {
                putString("type", req.verification.type)
                putString("setting", req.verification.setting)
                putString("expected", req.verification.expected)
            }
            Arguments.createMap().apply {
                putString("guidance_id", req.guidanceId)
                putString("setting", req.setting)
                putString("action", req.action)
                putString("target_element", req.targetElement)
                putString("target_application", req.targetApplication)
                putMap("expected_interaction", interactionMap)
                putMap("verification", verificationMap)
                putString("instruction_ml", req.instructionMl)
            }
        }
        return Arguments.createMap().apply {
            putString("command_id", result.commandId)
            putString("mode", mode)
            putMap("action_result", actionResultMap)
            if (guidanceMap != null) {
                putMap("guidance_request", guidanceMap)
            } else {
                putNull("guidance_request")
            }
        }
    }

    private fun snapshotToMap(snapshot: VoiceSessionSnapshot): WritableMap {
        return Arguments.createMap().apply {
            putString("state", snapshot.state.name)
            putString("sessionId", snapshot.sessionId)
            putBoolean("isRecording", snapshot.isRecording)
            putBoolean("isPlaying", snapshot.isPlaying)
            putBoolean("micPermissionGranted", sessionManager.hasMicrophonePermission())
            putString("errorCode", snapshot.errorCode)
            putString("errorMessageMl", snapshot.errorMessageMl)
        }
    }
}
