package com.assistme.companion.voice.actions

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.util.Log
import com.assistme.companion.voice.models.ActionResult
import com.assistme.companion.voice.models.ActionStatus
import com.assistme.companion.voice.models.DeviceAction
import com.assistme.companion.voice.models.ExecutionType
import com.assistme.companion.voice.models.VoiceCommand
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Controls screen brightness safely via [Settings.System] after verifying WRITE_SETTINGS access.
 * Always reads back the system brightness value to verify the change before reporting SUCCESS.
 */
class BrightnessController(private val context: Context) {

    companion object {
        private const val TAG = "AssistMeVoice"
        private const val MIN_BRIGHTNESS = 15
        private const val MAX_BRIGHTNESS = 255
        private const val STEP_SMALL = 20
        private const val STEP_MODERATE = 45
        private const val STEP_LARGE = 75
    }

    fun hasWriteSettingsPermission(): Boolean = Settings.System.canWrite(context)

    fun openWriteSettingsScreen(): Boolean {
        val intent = Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS).apply {
            data = Uri.parse("package:${context.packageName}")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed opening WRITE_SETTINGS screen: ${e.message}")
            false
        }
    }

    fun execute(command: VoiceCommand, actionId: ActionRegistry.ActionId): ActionResult {
        if (!hasWriteSettingsPermission()) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.PERMISSION_REQUIRED,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = false,
                messageMl = "സ്ക്രീനിന്റെ തെളിച്ചം മാറ്റാൻ സിസ്റ്റം സെറ്റിംഗ്സ് അനുമതി നൽകണം.",
                missingPermission = "WRITE_SETTINGS"
            )
        }

        val resolver = context.contentResolver
        val before = try {
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (e: Exception) {
            Log.e(TAG, "Failed reading current brightness: ${e.message}")
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.FAILED,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = false,
                messageMl = "നിലവിലെ തെളിച്ചം വായിക്കാൻ കഴിഞ്ഞില്ല."
            )
        }

        val step = when (command.parameters.amount) {
            "SMALL" -> STEP_SMALL
            "LARGE" -> STEP_LARGE
            else -> STEP_MODERATE
        }

        if (command.action == DeviceAction.DECREASE && before <= MIN_BRIGHTNESS) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.SUCCESS,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = true,
                previousValue = before.toString(),
                currentValue = before.toString(),
                messageMl = "സ്ക്രീനിന്റെ തെളിച്ചം ഇപ്പോൾ തന്നെ ഏറ്റവും കുറവാണ്."
            )
        }

        if (command.action == DeviceAction.INCREASE && before >= MAX_BRIGHTNESS) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.SUCCESS,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = true,
                previousValue = before.toString(),
                currentValue = before.toString(),
                messageMl = "സ്ക്രീനിന്റെ തെളിച്ചം ഇപ്പോൾ തന്നെ പരമാവധിയാണ്."
            )
        }

        val target = when (command.action) {
            DeviceAction.DECREASE -> (before - step).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
            DeviceAction.INCREASE -> (before + step).coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
            DeviceAction.SET_VALUE -> {
                val pct = (command.parameters.value ?: 50).coerceIn(0, 100)
                (MIN_BRIGHTNESS + ((MAX_BRIGHTNESS - MIN_BRIGHTNESS) * (pct / 100.0)).roundToInt())
                    .coerceIn(MIN_BRIGHTNESS, MAX_BRIGHTNESS)
            }
            else -> before
        }

        try {
            val mode = Settings.System.getInt(
                resolver,
                Settings.System.SCREEN_BRIGHTNESS_MODE,
                Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
            )
            if (mode == Settings.System.SCREEN_BRIGHTNESS_MODE_AUTOMATIC) {
                Settings.System.putInt(
                    resolver,
                    Settings.System.SCREEN_BRIGHTNESS_MODE,
                    Settings.System.SCREEN_BRIGHTNESS_MODE_MANUAL
                )
            }
            Settings.System.putInt(resolver, Settings.System.SCREEN_BRIGHTNESS, target)
        } catch (e: Exception) {
            Log.e(TAG, "Failed writing brightness: ${e.message}")
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.FAILED,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = false,
                previousValue = before.toString(),
                messageMl = "സ്ക്രീനിന്റെ തെളിച്ചം മാറ്റാൻ കഴിഞ്ഞില്ല."
            )
        }

        val after = try {
            Settings.System.getInt(resolver, Settings.System.SCREEN_BRIGHTNESS)
        } catch (_: Exception) {
            -1
        }

        val verified = when (command.action) {
            DeviceAction.DECREASE -> after in MIN_BRIGHTNESS until before
            DeviceAction.INCREASE -> after > before && after <= MAX_BRIGHTNESS
            DeviceAction.SET_VALUE -> after >= MIN_BRIGHTNESS && abs(after - target) <= 3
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
                currentValue = if (after >= 0) after.toString() else null,
                messageMl = "തെളിച്ചം മാറിയതായി സ്ഥിരീകരിക്കാൻ കഴിഞ്ഞില്ല."
            )
        }

        val successMessage = when (command.action) {
            DeviceAction.DECREASE -> "സ്ക്രീനിന്റെ തെളിച്ചം കുറച്ചിട്ടുണ്ട്."
            DeviceAction.INCREASE -> "സ്ക്രീനിന്റെ തെളിച്ചം കൂട്ടിയിട്ടുണ്ട്."
            else -> "സ്ക്രീനിന്റെ തെളിച്ചം ക്രമീകരിച്ചിട്ടുണ്ട്."
        }

        Log.i(TAG, "Brightness verified: $before -> $after")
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
