package com.assistme.companion.voice.actions

import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import com.assistme.companion.voice.models.ActionResult
import com.assistme.companion.voice.models.ActionStatus
import com.assistme.companion.voice.models.ExecutionType
import com.assistme.companion.voice.models.VoiceCommand

/**
 * Safely opens supported Android system settings screens and panels.
 * Reports [ActionStatus.REQUIRES_USER_ACTION] rather than SUCCESS when only navigation occurs.
 */
class SettingsNavigationController(private val context: Context) {

    companion object {
        private const val TAG = "AssistMeVoice"
    }

    fun execute(command: VoiceCommand, actionId: ActionRegistry.ActionId): ActionResult {
        val (intents, openedMsg) = when (actionId) {
            ActionRegistry.ActionId.OPEN_DISPLAY_SETTINGS -> {
                listOf(Intent(Settings.ACTION_DISPLAY_SETTINGS)) to
                    "ഡിസ്പ്ലേ സെറ്റിംഗ്സ് തുറന്നിട്ടുണ്ട്."
            }
            ActionRegistry.ActionId.OPEN_SOUND_SETTINGS -> {
                listOf(Intent(Settings.ACTION_SOUND_SETTINGS)) to
                    "സൗണ്ട് സെറ്റിംഗ്സ് തുറന്നിട്ടുണ്ട്."
            }
            ActionRegistry.ActionId.OPEN_INTERNET_SETTINGS -> {
                val list = ArrayList<Intent>()
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    list.add(Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY))
                }
                list.add(Intent(Settings.ACTION_WIRELESS_SETTINGS))
                list.add(Intent(Settings.ACTION_SETTINGS))
                list to "ഇന്റർനെറ്റ് സെറ്റിംഗ്സ് തുറന്നിട്ടുണ്ട്."
            }
            else -> {
                return ActionResult(
                    commandId = command.commandId,
                    status = ActionStatus.UNSUPPORTED,
                    action = actionId.name,
                    executionType = ExecutionType.SETTINGS_NAVIGATION,
                    verified = false,
                    messageMl = "ഈ സെറ്റിംഗ്സ് പേജ് ലഭ്യമല്ല."
                )
            }
        }

        for (intent in intents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            try {
                context.startActivity(intent)
                return ActionResult(
                    commandId = command.commandId,
                    status = ActionStatus.REQUIRES_USER_ACTION,
                    action = actionId.name,
                    executionType = ExecutionType.SETTINGS_NAVIGATION,
                    verified = false,
                    messageMl = openedMsg
                )
            } catch (e: Exception) {
                Log.w(TAG, "Settings intent ${intent.action} failed: ${e.message}")
            }
        }

        return ActionResult(
            commandId = command.commandId,
            status = ActionStatus.UNSUPPORTED,
            action = actionId.name,
            executionType = ExecutionType.SETTINGS_NAVIGATION,
            verified = false,
            messageMl = "സെറ്റിംഗ്സ് തുറക്കാൻ കഴിഞ്ഞില്ല."
        )
    }
}
