package com.assistme.companion.voice.actions

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import com.assistme.companion.voice.models.ActionResult
import com.assistme.companion.voice.models.ActionStatus
import com.assistme.companion.voice.models.ExecutionType
import com.assistme.companion.voice.models.VoiceCommand

/**
 * Handles Bluetooth requests using system-mediated confirmation ([BluetoothAdapter.ACTION_REQUEST_ENABLE])
 * and system settings ([Settings.ACTION_BLUETOOTH_SETTINGS]) without bypassing Android restrictions.
 */
class BluetoothController(private val context: Context) {

    companion object {
        private const val TAG = "AssistMeVoice"
        const val REQ_CODE_BLUETOOTH_ENABLE = 4203
    }

    fun hasBluetoothConnectPermission(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.BLUETOOTH_CONNECT
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun execute(
        command: VoiceCommand,
        actionId: ActionRegistry.ActionId,
        activity: Activity?
    ): ActionResult {
        val manager = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = manager?.adapter
            ?: return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.UNSUPPORTED,
                action = actionId.name,
                executionType = ExecutionType.SYSTEM_CONFIRMATION,
                verified = false,
                messageMl = "ഈ ഉപകരണത്തിൽ ബ്ലൂടൂത്ത് ലഭ്യമല്ല."
            )

        if (!hasBluetoothConnectPermission()) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.PERMISSION_REQUIRED,
                action = actionId.name,
                executionType = ExecutionType.SYSTEM_CONFIRMATION,
                verified = false,
                messageMl = "ബ്ലൂടൂത്ത് നിയന്ത്രിക്കാൻ ബ്ലൂടൂത്ത് അനുമതി നൽകണം.",
                missingPermission = "BLUETOOTH_CONNECT"
            )
        }

        val currentlyEnabled = try {
            adapter.isEnabled
        } catch (e: SecurityException) {
            return ActionResult(
                commandId = command.commandId,
                status = ActionStatus.PERMISSION_REQUIRED,
                action = actionId.name,
                executionType = ExecutionType.SYSTEM_CONFIRMATION,
                verified = false,
                messageMl = "ബ്ലൂടൂത്ത് അനുമതി ആവശ്യമാണ്.",
                missingPermission = "BLUETOOTH_CONNECT"
            )
        }

        when (actionId) {
            ActionRegistry.ActionId.ENABLE_BLUETOOTH -> {
                if (currentlyEnabled) {
                    return ActionResult(
                        commandId = command.commandId,
                        status = ActionStatus.SUCCESS,
                        action = actionId.name,
                        executionType = ExecutionType.DIRECT,
                        verified = true,
                        previousValue = "ON",
                        currentValue = "ON",
                        messageMl = "ബ്ലൂടൂത്ത് ഇപ്പോൾ തന്നെ ഓൺ ആണ്."
                    )
                }

                val enableIntent = Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)
                val launched = try {
                    if (activity != null) {
                        activity.startActivityForResult(enableIntent, REQ_CODE_BLUETOOTH_ENABLE)
                    } else {
                        enableIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                        context.startActivity(enableIntent)
                    }
                    true
                } catch (e: Exception) {
                    Log.e(TAG, "ACTION_REQUEST_ENABLE failed: ${e.message}")
                    false
                }

                return if (launched) {
                    ActionResult(
                        commandId = command.commandId,
                        status = ActionStatus.REQUIRES_USER_ACTION,
                        action = actionId.name,
                        executionType = ExecutionType.SYSTEM_CONFIRMATION,
                        verified = false,
                        previousValue = "OFF",
                        messageMl = "ബ്ലൂടൂത്ത് ഓൺ ആക്കാൻ ദയവായി സ്ക്രീനിൽ 'Allow' ടാപ്പ് ചെയ്യൂ."
                    )
                } else {
                    ActionResult(
                        commandId = command.commandId,
                        status = ActionStatus.FAILED,
                        action = actionId.name,
                        executionType = ExecutionType.SYSTEM_CONFIRMATION,
                        verified = false,
                        messageMl = "ബ്ലൂടൂത്ത് ഓൺ ചെയ്യാനുള്ള അനുമതി ബോക്സ് തുറക്കാൻ കഴിഞ്ഞില്ല."
                    )
                }
            }

            ActionRegistry.ActionId.DISABLE_BLUETOOTH -> {
                if (!currentlyEnabled) {
                    return ActionResult(
                        commandId = command.commandId,
                        status = ActionStatus.SUCCESS,
                        action = actionId.name,
                        executionType = ExecutionType.DIRECT,
                        verified = true,
                        previousValue = "OFF",
                        currentValue = "OFF",
                        messageMl = "ബ്ലൂടൂത്ത് ഇപ്പോൾ തന്നെ ഓഫ് ആണ്."
                    )
                }

                val opened = openBluetoothSettings()
                return if (opened) {
                    ActionResult(
                        commandId = command.commandId,
                        status = ActionStatus.REQUIRES_USER_ACTION,
                        action = actionId.name,
                        executionType = ExecutionType.SETTINGS_NAVIGATION,
                        verified = false,
                        previousValue = "ON",
                        messageMl = "ബ്ലൂടൂത്ത് ഓഫ് ആക്കാൻ സെറ്റിംഗ്സ് തുറന്നിട്ടുണ്ട്. ദയവായി അവിടെ നിന്ന് ഓഫ് ചെയ്യൂ."
                    )
                } else {
                    ActionResult(
                        commandId = command.commandId,
                        status = ActionStatus.UNSUPPORTED,
                        action = actionId.name,
                        executionType = ExecutionType.SETTINGS_NAVIGATION,
                        verified = false,
                        messageMl = "ബ്ലൂടൂത്ത് സെറ്റിംഗ്സ് തുറക്കാൻ കഴിഞ്ഞില്ല."
                    )
                }
            }

            ActionRegistry.ActionId.OPEN_BLUETOOTH_SETTINGS -> {
                val opened = openBluetoothSettings()
                return if (opened) {
                    ActionResult(
                        commandId = command.commandId,
                        status = ActionStatus.REQUIRES_USER_ACTION,
                        action = actionId.name,
                        executionType = ExecutionType.SETTINGS_NAVIGATION,
                        verified = false,
                        previousValue = if (currentlyEnabled) "ON" else "OFF",
                        messageMl = "ബ്ലൂടൂത്ത് സെറ്റിംഗ്സ് തുറന്നിട്ടുണ്ട്."
                    )
                } else {
                    ActionResult(
                        commandId = command.commandId,
                        status = ActionStatus.UNSUPPORTED,
                        action = actionId.name,
                        executionType = ExecutionType.SETTINGS_NAVIGATION,
                        verified = false,
                        messageMl = "ബ്ലൂടൂത്ത് സെറ്റിംഗ്സ് തുറക്കാൻ കഴിഞ്ഞില്ല."
                    )
                }
            }

            else -> {
                return ActionResult(
                    commandId = command.commandId,
                    status = ActionStatus.UNSUPPORTED,
                    action = actionId.name,
                    executionType = ExecutionType.SYSTEM_CONFIRMATION,
                    verified = false,
                    messageMl = "ഈ ബ്ലൂടൂത്ത് പ്രവർത്തനം പിന്തുണയ്ക്കുന്നില്ല."
                )
            }
        }
    }

    private fun openBluetoothSettings(): Boolean {
        val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return try {
            context.startActivity(intent)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed opening Bluetooth settings: ${e.message}")
            false
        }
    }
}
