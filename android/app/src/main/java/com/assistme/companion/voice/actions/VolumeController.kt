package com.assistme.companion.voice.actions

import android.content.Context
import android.media.AudioManager
import android.os.Build
import android.util.Log
import com.assistme.companion.voice.models.ActionResult
import com.assistme.companion.voice.models.ActionStatus
import com.assistme.companion.voice.models.DeviceAction
import com.assistme.companion.voice.models.ExecutionType
import com.assistme.companion.voice.models.VoiceCommand
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Controls Android media volume ([AudioManager.STREAM_MUSIC]) within device bounds
 * and verifies the resulting stream volume before reporting SUCCESS.
 */
class VolumeController(private val context: Context) {

    companion object {
        private const val TAG = "AssistMeVoice"
    }

    fun execute(command: VoiceCommand, actionId: ActionRegistry.ActionId): ActionResult {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.UNSUPPORTED,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = false,
                messageMl = "ശബ്ദ നിയന്ത്രണം ഈ ഉപകരണത്തിൽ ലഭ്യമല്ല."
            )

        val minVol = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            audioManager.getStreamMinVolume(AudioManager.STREAM_MUSIC)
        } else {
            0
        }
        val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
        val before = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)

        if (command.action == DeviceAction.DECREASE && before <= minVol) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.SUCCESS,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = true,
                previousValue = before.toString(),
                currentValue = before.toString(),
                messageMl = "ശബ്ദം ഇപ്പോൾ തന്നെ ഏറ്റവും കുറവാണ്."
            )
        }

        if (command.action == DeviceAction.INCREASE && before >= maxVol) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.SUCCESS,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = true,
                previousValue = before.toString(),
                currentValue = before.toString(),
                messageMl = "ശബ്ദം ഇപ്പോൾ തന്നെ പരമാവധിയാണ്."
            )
        }

        val step = when (command.parameters.amount) {
            "SMALL" -> 1
            "LARGE" -> maxOf(2, maxVol / 3)
            else -> maxOf(1, maxVol / 5)
        }

        val target = when (command.action) {
            DeviceAction.DECREASE -> (before - step).coerceIn(minVol, maxVol)
            DeviceAction.INCREASE -> (before + step).coerceIn(minVol, maxVol)
            DeviceAction.SET_VALUE -> {
                val pct = (command.parameters.value ?: 50).coerceIn(0, 100)
                (minVol + ((maxVol - minVol) * (pct / 100.0)).roundToInt()).coerceIn(minVol, maxVol)
            }
            else -> before
        }

        try {
            audioManager.setStreamVolume(
                AudioManager.STREAM_MUSIC,
                target,
                AudioManager.FLAG_SHOW_UI
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException setting volume: ${e.message}")
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.PERMISSION_REQUIRED,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = false,
                previousValue = before.toString(),
                messageMl = "ശബ്ദം മാറ്റാൻ അനുമതി തടഞ്ഞിരിക്കുന്നു."
            )
        }

        val after = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val verified = when (command.action) {
            DeviceAction.DECREASE -> after in minVol until before
            DeviceAction.INCREASE -> after in (before + 1)..maxVol
            DeviceAction.SET_VALUE -> abs(after - target) <= 1
            else -> false
        }

        if (!verified) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.FAILED,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = false,
                previousValue = before.toString(),
                currentValue = after.toString(),
                messageMl = "ശബ്ദം മാറിയതായി സ്ഥിരീകരിക്കാൻ കഴിഞ്ഞില്ല."
            )
        }

        val successMessage = when (command.action) {
            DeviceAction.DECREASE -> "മീഡിയ ശബ്ദം കുറച്ചിട്ടുണ്ട്."
            DeviceAction.INCREASE -> "മീഡിയ ശബ്ദം കൂട്ടിയിട്ടുണ്ട്."
            else -> "മീഡിയ ശബ്ദം ക്രമീകരിച്ചിട്ടുണ്ട്."
        }

        Log.i(TAG, "Media volume verified: $before -> $after (max=$maxVol)")
        return ActionResult(
            commandId = command.commandId,
            status = ActionStatus.SUCCESS,
            action = actionId.name,
            executionType = ExecutionType.DIRECT,
            verified = true,
            previousValue = before.toString(),
            currentValue = after.toString(),
            messageMl = successMessage
        )
    }
}
