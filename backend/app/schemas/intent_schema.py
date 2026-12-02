"""Canonical voice command and Action Registry schemas."""

from enum import Enum
from typing import Literal

from pydantic import BaseModel, ConfigDict, Field


class DeviceSetting(str, Enum):
    """Supported smartphone settings."""

    BRIGHTNESS = "BRIGHTNESS"
    MEDIA_VOLUME = "MEDIA_VOLUME"
    WIFI = "WIFI"
    BLUETOOTH = "BLUETOOTH"
    MOBILE_DATA = "MOBILE_DATA"
    DISPLAY_SETTINGS = "DISPLAY_SETTINGS"
    SOUND_SETTINGS = "SOUND_SETTINGS"
    UNKNOWN = "UNKNOWN"


class AssistanceMode(str, Enum):
    """Strict distinction between direct execution, visual guidance, and clarification."""

    EXECUTE = "EXECUTE"
    GUIDE = "GUIDE"
    CLARIFY = "CLARIFY"


class DeviceAction(str, Enum):
    """Allowed high-level actions."""

    INCREASE = "INCREASE"
    DECREASE = "DECREASE"
    ENABLE = "ENABLE"
    DISABLE = "DISABLE"
    SET_VALUE = "SET_VALUE"
    OPEN_SETTINGS = "OPEN_SETTINGS"
    UNKNOWN = "UNKNOWN"


class GuidanceInteraction(str, Enum):
    """Expected user gesture for GUIDE mode."""

    DRAG_LEFT = "DRAG_LEFT"
    DRAG_RIGHT = "DRAG_RIGHT"
    TAP = "TAP"
    SWIPE_DOWN = "SWIPE_DOWN"
    SWIPE_UP = "SWIPE_UP"
    NONE = "NONE"


class TargetElement(str, Enum):
    """Target UI element identifiers for future visual guidance."""

    BRIGHTNESS_SLIDER = "BRIGHTNESS_SLIDER"
    VOLUME_SLIDER = "VOLUME_SLIDER"
    WIFI_TOGGLE = "WIFI_TOGGLE"
    BLUETOOTH_TOGGLE = "BLUETOOTH_TOGGLE"
    MOBILE_DATA_TOGGLE = "MOBILE_DATA_TOGGLE"
    DISPLAY_SETTINGS_ITEM = "DISPLAY_SETTINGS_ITEM"
    SOUND_SETTINGS_ITEM = "SOUND_SETTINGS_ITEM"
    INTERNET_SETTINGS_ITEM = "INTERNET_SETTINGS_ITEM"
    NONE = "NONE"


class ActionId(str, Enum):
    """Allowlisted Action Registry identifiers (never invented by LLM)."""

    INCREASE_BRIGHTNESS = "INCREASE_BRIGHTNESS"
    DECREASE_BRIGHTNESS = "DECREASE_BRIGHTNESS"
    SET_BRIGHTNESS = "SET_BRIGHTNESS"
    GUIDE_BRIGHTNESS_INCREASE = "GUIDE_BRIGHTNESS_INCREASE"
    GUIDE_BRIGHTNESS_DECREASE = "GUIDE_BRIGHTNESS_DECREASE"

    INCREASE_MEDIA_VOLUME = "INCREASE_MEDIA_VOLUME"
    DECREASE_MEDIA_VOLUME = "DECREASE_MEDIA_VOLUME"
    SET_MEDIA_VOLUME = "SET_MEDIA_VOLUME"
    GUIDE_VOLUME_INCREASE = "GUIDE_VOLUME_INCREASE"
    GUIDE_VOLUME_DECREASE = "GUIDE_VOLUME_DECREASE"

    ENABLE_WIFI = "ENABLE_WIFI"
    DISABLE_WIFI = "DISABLE_WIFI"
    OPEN_WIFI_SETTINGS = "OPEN_WIFI_SETTINGS"
    GUIDE_WIFI_ENABLE = "GUIDE_WIFI_ENABLE"
    GUIDE_WIFI_DISABLE = "GUIDE_WIFI_DISABLE"

    ENABLE_BLUETOOTH = "ENABLE_BLUETOOTH"
    DISABLE_BLUETOOTH = "DISABLE_BLUETOOTH"
    OPEN_BLUETOOTH_SETTINGS = "OPEN_BLUETOOTH_SETTINGS"
    GUIDE_BLUETOOTH_ENABLE = "GUIDE_BLUETOOTH_ENABLE"
    GUIDE_BLUETOOTH_DISABLE = "GUIDE_BLUETOOTH_DISABLE"

    OPEN_DISPLAY_SETTINGS = "OPEN_DISPLAY_SETTINGS"
    OPEN_SOUND_SETTINGS = "OPEN_SOUND_SETTINGS"
    OPEN_INTERNET_SETTINGS = "OPEN_INTERNET_SETTINGS"


class CommandParameters(BaseModel):
    """Validated parameters attached to a structured voice command."""

    model_config = ConfigDict(extra="forbid")

    amount: Literal["SMALL", "MODERATE", "LARGE"] | None = None
    value: int | None = Field(default=None, ge=0, le=100)
    target: TargetElement | None = None
    interaction: GuidanceInteraction | None = None


class StructuredIntent(BaseModel):
    """Structured intent payload validated against the Action Registry."""

    model_config = ConfigDict(extra="forbid")

    intent: Literal[
        "CONTROL_DEVICE_SETTING",
        "CLARIFICATION_NEEDED",
        "UNSUPPORTED_REQUEST",
    ] = "CONTROL_DEVICE_SETTING"
    setting: DeviceSetting
    mode: AssistanceMode
    action: DeviceAction
    action_id: ActionId | None = None
    parameters: CommandParameters = Field(default_factory=CommandParameters)
    confidence: float = Field(default=0.0, ge=0.0, le=1.0)
    requires_confirmation: bool = False
    clarification_ml: str | None = None


# Canonical mapping from (setting, mode, action) to allowlisted ActionId
ACTION_REGISTRY_MAP: dict[
    tuple[DeviceSetting, AssistanceMode, DeviceAction], ActionId
] = {
    (DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.INCREASE): ActionId.INCREASE_BRIGHTNESS,
    (DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.DECREASE): ActionId.DECREASE_BRIGHTNESS,
    (DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.SET_VALUE): ActionId.SET_BRIGHTNESS,
    (DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS): ActionId.OPEN_DISPLAY_SETTINGS,
    (DeviceSetting.BRIGHTNESS, AssistanceMode.GUIDE, DeviceAction.INCREASE): ActionId.GUIDE_BRIGHTNESS_INCREASE,
    (DeviceSetting.BRIGHTNESS, AssistanceMode.GUIDE, DeviceAction.DECREASE): ActionId.GUIDE_BRIGHTNESS_DECREASE,

    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.INCREASE): ActionId.INCREASE_MEDIA_VOLUME,
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.DECREASE): ActionId.DECREASE_MEDIA_VOLUME,
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.SET_VALUE): ActionId.SET_MEDIA_VOLUME,
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS): ActionId.OPEN_SOUND_SETTINGS,
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.GUIDE, DeviceAction.INCREASE): ActionId.GUIDE_VOLUME_INCREASE,
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.GUIDE, DeviceAction.DECREASE): ActionId.GUIDE_VOLUME_DECREASE,

    (DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.ENABLE): ActionId.ENABLE_WIFI,
    (DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.DISABLE): ActionId.DISABLE_WIFI,
    (DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS): ActionId.OPEN_WIFI_SETTINGS,
    (DeviceSetting.WIFI, AssistanceMode.GUIDE, DeviceAction.ENABLE): ActionId.GUIDE_WIFI_ENABLE,
    (DeviceSetting.WIFI, AssistanceMode.GUIDE, DeviceAction.DISABLE): ActionId.GUIDE_WIFI_DISABLE,

    (DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.ENABLE): ActionId.ENABLE_BLUETOOTH,
    (DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.DISABLE): ActionId.DISABLE_BLUETOOTH,
    (DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS): ActionId.OPEN_BLUETOOTH_SETTINGS,
    (DeviceSetting.BLUETOOTH, AssistanceMode.GUIDE, DeviceAction.ENABLE): ActionId.GUIDE_BLUETOOTH_ENABLE,
    (DeviceSetting.BLUETOOTH, AssistanceMode.GUIDE, DeviceAction.DISABLE): ActionId.GUIDE_BLUETOOTH_DISABLE,

    (DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.ENABLE): ActionId.OPEN_INTERNET_SETTINGS,
    (DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.DISABLE): ActionId.OPEN_INTERNET_SETTINGS,
    (DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS): ActionId.OPEN_INTERNET_SETTINGS,

    (DeviceSetting.DISPLAY_SETTINGS, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS): ActionId.OPEN_DISPLAY_SETTINGS,
    (DeviceSetting.SOUND_SETTINGS, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS): ActionId.OPEN_SOUND_SETTINGS,
}
