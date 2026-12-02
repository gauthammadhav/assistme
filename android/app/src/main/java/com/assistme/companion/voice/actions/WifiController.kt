package com.assistme.companion.voice.actions

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.assistme.companion.voice.models.ActionResult
import com.assistme.companion.voice.models.ActionStatus
import com.assistme.companion.voice.models.ExecutionType
import com.assistme.companion.voice.models.VoiceCommand

/**
 * Handles Wi-Fi requests via Android's supported Settings Panel / Wi-Fi Settings UI
 * (direct WifiManager.setWifiEnabled is restricted on Android 10+).
 */
class WifiController(private val context: Context) {

    companion object {
        private const val TAG = "AssistMeVoice"
    }

    fun execute(command: VoiceCommand, actionId: ActionRegistry.ActionId): ActionResult {
        val currentlyEnabled = readWifiEnabledSafely()

        if (actionId == ActionRegistry.ActionId.ENABLE_WIFI && currentlyEnabled == true) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.SUCCESS,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = true,
                previousValue = "ON",
                currentValue = "ON",
                messageMl = "വൈഫൈ ഇപ്പോൾ തന്നെ ഓൺ ആണ്."
            )
        }

        if (actionId == ActionRegistry.ActionId.DISABLE_WIFI && currentlyEnabled == false) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.SUCCESS,
                action = actionId.name,
                executionType = ExecutionType.DIRECT,
                verified = true,
                previousValue = "OFF",
                currentValue = "OFF",
                messageMl = "വൈഫൈ ഇപ്പോൾ തന്നെ ഓഫ് ആണ്."
            )
        }

        val openedPanel = openWifiInterface(preferPanel = actionId != ActionRegistry.ActionId.OPEN_WIFI_SETTINGS)
        if (!openedPanel) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.UNSUPPORTED,
                action = actionId.name,
                executionType = ExecutionType.SYSTEM_PANEL,
                verified = false,
                previousValue = currentlyEnabled?.let { if (it) "ON" else "OFF" },
                messageMl = "വൈഫൈ സെറ്റിംഗ്സ് തുറക്കാൻ കഴിഞ്ഞില്ല."
            )
        }

        val prompt = when (actionId) {
            ActionRegistry.ActionId.ENABLE_WIFI ->
                "വൈഫൈ ഓൺ ചെയ്യാൻ സിസ്റ്റം പാനൽ തുറന്നിട്ടുണ്ട്. ദയവായി വൈഫൈ സ്വിച്ച് ഓൺ ചെയ്യൂ."
            ActionRegistry.ActionId.DISABLE_WIFI ->
                "വൈഫൈ ഓഫ് ചെയ്യാൻ സിസ്റ്റം പാനൽ തുറന്നിട്ടുണ്ട്. ദയവായി വൈഫൈ സ്വിച്ച് ഓഫ് ചെയ്യൂ."
            else ->
                "വൈഫൈ സെറ്റിംഗ്സ് തുറന്നിട്ടുണ്ട്."
        }

        return ActionResult(
            commandId = command.commandId,
            status = ActionStatus.REQUIRES_USER_ACTION,
            action = actionId.name,
            executionType = ExecutionType.SYSTEM_PANEL,
            verified = false,
            previousValue = currentlyEnabled?.let { if (it) "ON" else "OFF" },
            messageMl = prompt
        )
    }

    private fun readWifiEnabledSafely(): Boolean? {
        if (ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_WIFI_STATE)
            != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        return try {
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            wm?.isWifiEnabled
        } catch (_: Exception) {
            null
        }
    }

    private fun openWifiInterface(preferPanel: Boolean): Boolean {
        if (preferPanel && Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val panelIntent = Intent(Settings.Panel.ACTION_WIFI).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            try {
                context.startActivity(panelIntent)
                return true
            } catch (e: ActivityNotFoundException) {
                Log.w(TAG, "ACTION_WIFI panel unavailable, falling back: ${e.message}")
            } catch (e: Exception) {
                Log.w(TAG, "Failed launching ACTION_WIFI panel: ${e.message}")
            }
        }

        val settingsIntent = Intent(Settings.ACTION_WIFI_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(settingsIntent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed launching ACTION_WIFI_SETTINGS: ${e.message}")
            false
        }
    }
}
