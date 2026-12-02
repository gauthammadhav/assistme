package com.assistme.companion.voice.actions

import android.app.Activity
import android.content.Context
import com.assistme.companion.voice.models.ActionResult
import com.assistme.companion.voice.models.ActionStatus
import com.assistme.companion.voice.models.ExecutionType
import com.assistme.companion.voice.models.VoiceCommand

/**
 * Routes validated EXECUTE commands to their dedicated Kotlin device controller.
 */
class DeviceActionDispatcher(context: Context) {

    val brightnessController = BrightnessController(context.applicationContext)
    val volumeController = VolumeController(context.applicationContext)
    val wifiController = WifiController(context.applicationContext)
    val bluetoothController = BluetoothController(context.applicationContext)
    val settingsController = SettingsNavigationController(context.applicationContext)

    fun dispatchExecute(
        command: VoiceCommand,
        actionId: ActionRegistry.ActionId,
        activity: Activity?
    ): ActionResult {
        return when (actionId) {
            ActionRegistry.ActionId.INCREASE_BRIGHTNESS,
            ActionRegistry.ActionId.DECREASE_BRIGHTNESS,
            ActionRegistry.ActionId.SET_BRIGHTNESS ->
                brightnessController.execute(command, actionId)

            ActionRegistry.ActionId.INCREASE_MEDIA_VOLUME,
            ActionRegistry.ActionId.DECREASE_MEDIA_VOLUME,
            ActionRegistry.ActionId.SET_MEDIA_VOLUME ->
                volumeController.execute(command, actionId)

            ActionRegistry.ActionId.ENABLE_WIFI,
            ActionRegistry.ActionId.DISABLE_WIFI,
            ActionRegistry.ActionId.OPEN_WIFI_SETTINGS ->
                wifiController.execute(command, actionId)

            ActionRegistry.ActionId.ENABLE_BLUETOOTH,
            ActionRegistry.ActionId.DISABLE_BLUETOOTH,
            ActionRegistry.ActionId.OPEN_BLUETOOTH_SETTINGS ->
                bluetoothController.execute(command, actionId, activity)

            ActionRegistry.ActionId.OPEN_DISPLAY_SETTINGS,
            ActionRegistry.ActionId.OPEN_SOUND_SETTINGS,
            ActionRegistry.ActionId.OPEN_INTERNET_SETTINGS ->
                settingsController.execute(command, actionId)

            ActionRegistry.ActionId.GUIDE_BRIGHTNESS_INCREASE,
            ActionRegistry.ActionId.GUIDE_BRIGHTNESS_DECREASE,
            ActionRegistry.ActionId.GUIDE_VOLUME_INCREASE,
            ActionRegistry.ActionId.GUIDE_VOLUME_DECREASE,
            ActionRegistry.ActionId.GUIDE_WIFI_ENABLE,
            ActionRegistry.ActionId.GUIDE_WIFI_DISABLE,
            ActionRegistry.ActionId.GUIDE_BLUETOOTH_ENABLE,
            ActionRegistry.ActionId.GUIDE_BLUETOOTH_DISABLE ->
                ActionResult(
                    commandId = command.commandId,
                    status = ActionStatus.UNSUPPORTED,
                    action = actionId.name,
                    executionType = ExecutionType.GUIDANCE,
                    verified = false,
                    messageMl = "വഴികാട്ടി മോഡ് വഴി മാത്രം ഇത് പ്രവർത്തിപ്പിക്കാം."
                )
        }
    }
}
