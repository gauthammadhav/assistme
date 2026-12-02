package com.assistme.companion.voice.actions

import com.assistme.companion.voice.models.AssistanceMode
import com.assistme.companion.voice.models.DeviceAction
import com.assistme.companion.voice.models.DeviceSetting

/**
 * Allowlist of all voice actions permitted in the Android layer.
 * The AI/backend can never invent or execute arbitrary operations outside this registry.
 */
object ActionRegistry {

    enum class ActionId {
        INCREASE_BRIGHTNESS,
        DECREASE_BRIGHTNESS,
        SET_BRIGHTNESS,
        GUIDE_BRIGHTNESS_INCREASE,
        GUIDE_BRIGHTNESS_DECREASE,

        INCREASE_MEDIA_VOLUME,
        DECREASE_MEDIA_VOLUME,
        SET_MEDIA_VOLUME,
        GUIDE_VOLUME_INCREASE,
        GUIDE_VOLUME_DECREASE,

        ENABLE_WIFI,
        DISABLE_WIFI,
        OPEN_WIFI_SETTINGS,
        GUIDE_WIFI_ENABLE,
        GUIDE_WIFI_DISABLE,

        ENABLE_BLUETOOTH,
        DISABLE_BLUETOOTH,
        OPEN_BLUETOOTH_SETTINGS,
        GUIDE_BLUETOOTH_ENABLE,
        GUIDE_BLUETOOTH_DISABLE,

        OPEN_DISPLAY_SETTINGS,
        OPEN_SOUND_SETTINGS,
        OPEN_INTERNET_SETTINGS
    }

    private data class Key(
        val setting: DeviceSetting,
        val mode: AssistanceMode,
        val action: DeviceAction
    )

    private val registry: Map<Key, ActionId> = mapOf(
        Key(DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.INCREASE) to ActionId.INCREASE_BRIGHTNESS,
        Key(DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.DECREASE) to ActionId.DECREASE_BRIGHTNESS,
        Key(DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.SET_VALUE) to ActionId.SET_BRIGHTNESS,
        Key(DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS) to ActionId.OPEN_DISPLAY_SETTINGS,
        Key(DeviceSetting.BRIGHTNESS, AssistanceMode.GUIDE, DeviceAction.INCREASE) to ActionId.GUIDE_BRIGHTNESS_INCREASE,
        Key(DeviceSetting.BRIGHTNESS, AssistanceMode.GUIDE, DeviceAction.DECREASE) to ActionId.GUIDE_BRIGHTNESS_DECREASE,

        Key(DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.INCREASE) to ActionId.INCREASE_MEDIA_VOLUME,
        Key(DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.DECREASE) to ActionId.DECREASE_MEDIA_VOLUME,
        Key(DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.SET_VALUE) to ActionId.SET_MEDIA_VOLUME,
        Key(DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS) to ActionId.OPEN_SOUND_SETTINGS,
        Key(DeviceSetting.MEDIA_VOLUME, AssistanceMode.GUIDE, DeviceAction.INCREASE) to ActionId.GUIDE_VOLUME_INCREASE,
        Key(DeviceSetting.MEDIA_VOLUME, AssistanceMode.GUIDE, DeviceAction.DECREASE) to ActionId.GUIDE_VOLUME_DECREASE,

        Key(DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.ENABLE) to ActionId.ENABLE_WIFI,
        Key(DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.DISABLE) to ActionId.DISABLE_WIFI,
        Key(DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS) to ActionId.OPEN_WIFI_SETTINGS,
        Key(DeviceSetting.WIFI, AssistanceMode.GUIDE, DeviceAction.ENABLE) to ActionId.GUIDE_WIFI_ENABLE,
        Key(DeviceSetting.WIFI, AssistanceMode.GUIDE, DeviceAction.DISABLE) to ActionId.GUIDE_WIFI_DISABLE,

        Key(DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.ENABLE) to ActionId.ENABLE_BLUETOOTH,
        Key(DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.DISABLE) to ActionId.DISABLE_BLUETOOTH,
        Key(DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS) to ActionId.OPEN_BLUETOOTH_SETTINGS,
        Key(DeviceSetting.BLUETOOTH, AssistanceMode.GUIDE, DeviceAction.ENABLE) to ActionId.GUIDE_BLUETOOTH_ENABLE,
        Key(DeviceSetting.BLUETOOTH, AssistanceMode.GUIDE, DeviceAction.DISABLE) to ActionId.GUIDE_BLUETOOTH_DISABLE,

        Key(DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.ENABLE) to ActionId.OPEN_INTERNET_SETTINGS,
        Key(DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.DISABLE) to ActionId.OPEN_INTERNET_SETTINGS,
        Key(DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS) to ActionId.OPEN_INTERNET_SETTINGS,

        Key(DeviceSetting.DISPLAY_SETTINGS, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS) to ActionId.OPEN_DISPLAY_SETTINGS,
        Key(DeviceSetting.SOUND_SETTINGS, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS) to ActionId.OPEN_SOUND_SETTINGS
    )

    fun resolve(
        setting: DeviceSetting,
        mode: AssistanceMode,
        action: DeviceAction
    ): ActionId? = registry[Key(setting, mode, action)]

    fun fromName(name: String?): ActionId? {
        if (name.isNullOrBlank()) return null
        return try {
            ActionId.valueOf(name.trim().uppercase())
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun isAllowed(actionId: ActionId): Boolean = registry.values.contains(actionId)
}
