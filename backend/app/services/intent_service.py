"""Hybrid intent understanding engine: deterministic Malayalam/code-mixed rules + Sarvam-105B."""

from dataclasses import dataclass
import json
import re
from typing import Literal

import httpx

from app.core.config import Settings
from app.schemas.intent_schema import (
    ACTION_REGISTRY_MAP,
    ActionId,
    AssistanceMode,
    CommandParameters,
    DeviceAction,
    DeviceSetting,
    GuidanceInteraction,
    StructuredIntent,
    TargetElement,
)

# Deterministic guidance target & interaction defaults
GUIDANCE_TARGET_MAP: dict[tuple[DeviceSetting, DeviceAction], tuple[TargetElement, GuidanceInteraction]] = {
    (DeviceSetting.BRIGHTNESS, DeviceAction.DECREASE): (
        TargetElement.BRIGHTNESS_SLIDER,
        GuidanceInteraction.DRAG_LEFT,
    ),
    (DeviceSetting.BRIGHTNESS, DeviceAction.INCREASE): (
        TargetElement.BRIGHTNESS_SLIDER,
        GuidanceInteraction.DRAG_RIGHT,
    ),
    (DeviceSetting.MEDIA_VOLUME, DeviceAction.DECREASE): (
        TargetElement.VOLUME_SLIDER,
        GuidanceInteraction.DRAG_LEFT,
    ),
    (DeviceSetting.MEDIA_VOLUME, DeviceAction.INCREASE): (
        TargetElement.VOLUME_SLIDER,
        GuidanceInteraction.DRAG_RIGHT,
    ),
    (DeviceSetting.WIFI, DeviceAction.ENABLE): (
        TargetElement.WIFI_TOGGLE,
        GuidanceInteraction.TAP,
    ),
    (DeviceSetting.WIFI, DeviceAction.DISABLE): (
        TargetElement.WIFI_TOGGLE,
        GuidanceInteraction.TAP,
    ),
    (DeviceSetting.BLUETOOTH, DeviceAction.ENABLE): (
        TargetElement.BLUETOOTH_TOGGLE,
        GuidanceInteraction.TAP,
    ),
    (DeviceSetting.BLUETOOTH, DeviceAction.DISABLE): (
        TargetElement.BLUETOOTH_TOGGLE,
        GuidanceInteraction.TAP,
    ),
}

# Malayalam response templates per (setting, mode, action)
RESPONSE_ML_MAP: dict[tuple[DeviceSetting, AssistanceMode, DeviceAction], str] = {
    (DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.DECREASE):
        "ശരി, സ്ക്രീനിന്റെ തെളിച്ചം കുറയ്ക്കാം.",
    (DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.INCREASE):
        "ശരി, സ്ക്രീനിന്റെ തെളിച്ചം കൂട്ടാം.",
    (DeviceSetting.BRIGHTNESS, AssistanceMode.EXECUTE, DeviceAction.SET_VALUE):
        "ശരി, സ്ക്രീനിന്റെ തെളിച്ചം ക്രമീകരിക്കാം.",
    (DeviceSetting.BRIGHTNESS, AssistanceMode.GUIDE, DeviceAction.DECREASE):
        "ശരി, സ്ക്രീനിന്റെ തെളിച്ചം കുറയ്ക്കാൻ ഞാൻ കാണിച്ചു തരാം.",
    (DeviceSetting.BRIGHTNESS, AssistanceMode.GUIDE, DeviceAction.INCREASE):
        "ശരി, സ്ക്രീനിന്റെ തെളിച്ചം കൂട്ടാൻ ഞാൻ കാണിച്ചു തരാം.",
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.DECREASE):
        "ശരി, ശബ്ദം കുറയ്ക്കാം.",
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.INCREASE):
        "ശരി, ശബ്ദം കൂട്ടാം.",
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.EXECUTE, DeviceAction.SET_VALUE):
        "ശരി, ശബ്ദം ക്രമീകരിക്കാം.",
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.GUIDE, DeviceAction.DECREASE):
        "ശരി, ശബ്ദം കുറയ്ക്കാൻ ഞാൻ കാണിച്ചു തരാം.",
    (DeviceSetting.MEDIA_VOLUME, AssistanceMode.GUIDE, DeviceAction.INCREASE):
        "ശരി, ശബ്ദം കൂട്ടാൻ ഞാൻ കാണിച്ചു തരാം.",
    (DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.ENABLE):
        "ശരി, വൈഫൈ ഓൺ ചെയ്യാനുള്ള സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.DISABLE):
        "ശരി, വൈഫൈ ഓഫ് ചെയ്യാനുള്ള സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.WIFI, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS):
        "ശരി, വൈഫൈ സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.WIFI, AssistanceMode.GUIDE, DeviceAction.ENABLE):
        "ശരി, വൈഫൈ ഓൺ ചെയ്യുന്നത് എങ്ങനെയെന്ന് ഞാൻ കാണിച്ചു തരാം.",
    (DeviceSetting.WIFI, AssistanceMode.GUIDE, DeviceAction.DISABLE):
        "ശരി, വൈഫൈ ഓഫ് ചെയ്യുന്നത് എങ്ങനെയെന്ന് ഞാൻ കാണിച്ചു തരാം.",
    (DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.ENABLE):
        "ശരി, ബ്ലൂടൂത്ത് ഓൺ ചെയ്യാം.",
    (DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.DISABLE):
        "ശരി, ബ്ലൂടൂത്ത് ഓഫ് ചെയ്യാനുള്ള സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.BLUETOOTH, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS):
        "ശരി, ബ്ലൂടൂത്ത് സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.BLUETOOTH, AssistanceMode.GUIDE, DeviceAction.ENABLE):
        "ശരി, ബ്ലൂടൂത്ത് ഓൺ ചെയ്യുന്നത് എങ്ങനെയെന്ന് ഞാൻ കാണിച്ചു തരാം.",
    (DeviceSetting.BLUETOOTH, AssistanceMode.GUIDE, DeviceAction.DISABLE):
        "ശരി, ബ്ലൂടൂത്ത് ഓഫ് ചെയ്യുന്നത് എങ്ങനെയെന്ന് ഞാൻ കാണിച്ചു തരാം.",
    (DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS):
        "ശരി, ഇന്റർനെറ്റ് സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.ENABLE):
        "ശരി, ഇന്റർനെറ്റ് സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.MOBILE_DATA, AssistanceMode.EXECUTE, DeviceAction.DISABLE):
        "ശരി, ഇന്റർനെറ്റ് സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.DISPLAY_SETTINGS, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS):
        "ശരി, ഡിസ്പ്ലേ സെറ്റിംഗ്സ് തുറക്കാം.",
    (DeviceSetting.SOUND_SETTINGS, AssistanceMode.EXECUTE, DeviceAction.OPEN_SETTINGS):
        "ശരി, സൗണ്ട് സെറ്റിംഗ്സ് തുറക്കാം.",
}

DEFAULT_CLARIFY_ML = "ക്ഷമിക്കണം, എനിക്ക് അത് വ്യക്തമായില്ല. എന്താണ് ചെയ്യേണ്ടതെന്ന് ഒരിക്കൽ കൂടി പറയാമോ?"
UNSUPPORTED_REQUEST_ML = "ക്ഷമിക്കണം, ആ സൗകര്യം ഇപ്പോൾ ലഭ്യമല്ല. ബ്രൈറ്റ്നസ്, ശബ്ദം, വൈഫൈ, അല്ലെങ്കിൽ ബ്ലൂടൂത്ത് നിയന്ത്രിക്കാൻ പറയാം."


@dataclass(frozen=True)
class IntentResult:
    """Result from the hybrid intent engine."""

    intent: StructuredIntent
    response_ml: str
    source: Literal["RULE_ENGINE", "SARVAM_105B", "FALLBACK"]


# Pattern sets for Layer A deterministic matching (Malayalam Unicode + Manglish + English)
_GUIDE_CUES = [
    r"kaanichu\s*th(?:aa|a|aramo|arumo|aru)",
    r"kanichu\s*th(?:aa|a|aramo|arumo|aru)",
    r"padippikk(?:u|oo|aam|amo|umo)",
    r"engane\b",
    r"how\s+to\b",
    r"teach\s+me\b",
    r"show\s+me\s+how\b",
    r"കാണിച്ചു\s*ത(?:രൂ|രാമോ|രുമോ|രാം|ാ)",
    r"പഠിപ്പിക്ക(?:ൂ|ാമോ|ുമോ)",
    r"എങ്ങനെ",
]

_SHOW_SETTINGS_CUES = [
    r"\bsettings\b",
    r"സെറ്റിംഗ്സ്",
    r"സെറ്റിങ്സ്",
]

_OPEN_VERBS = [
    r"\bopen\b",
    r"\bthurakku\b",
    r"\bthurakk\b",
    r"kaanichu\s*th(?:aa|a|aramo|arumo|oo)",
    r"kanichu\s*th(?:aa|a|aramo|arumo|oo)",
    r"തുറക്ക(?:ൂ|ുക)",
    r"കാണിക്ക(?:ൂ|ുക)",
]

_BRIGHTNESS_TERMS = [
    r"\bbrightness\b",
    r"\bbright\b",
    r"\bvelicham\b",
    r"\bthelicham\b",
    r"\bscreen\s+light\b",
    r"ബ്രൈറ്റ്നസ്",
    r"ബ്രൈറ്റ്നെസ്സ്",
    r"ബ്രൈറ്റ്",
    r"തെളിച്ചം",
    r"വെളിച്ചം",
]

_VOLUME_TERMS = [
    r"\bvolume\b",
    r"\bshabdam\b",
    r"\bsound\b",
    r"\bmute\b",
    r"വോളിയം",
    r"വോള്യം",
    r"ശബ്ദം",
    r"സൗണ്ട്",
]

_WIFI_TERMS = [
    r"\bwi-?fi\b",
    r"\bwifi\b",
    r"വൈ-?ഫൈ",
    r"വൈഫൈ",
]

_BLUETOOTH_TERMS = [
    r"\bbluetooth\b",
    r"ബ്ലൂ\s*ടൂത്ത്",
]

_INTERNET_DATA_TERMS = [
    r"\bmobile\s+data\b",
    r"\binternet\b",
    r"\bnet\b",
    r"ഇന്റർനെറ്റ്",
    r"മൊബൈൽ\s*ഡാറ്റ",
    r"ഡാറ്റ",
    r"നെറ്റ്",
]

_DISPLAY_SETTINGS_TERMS = [
    r"\bdisplay\s+settings\b",
    r"\bscreen\s+settings\b",
    r"ഡിസ്പ്ലേ\s*സെറ്റിംഗ്സ്",
    r"ഡിസ്പ്ലേ\s*സെറ്റിങ്സ്",
]

_SOUND_SETTINGS_TERMS = [
    r"\bsound\s+settings\b",
    r"\baudio\s+settings\b",
    r"\bvolume\s+settings\b",
    r"സൗണ്ട്\s*സെറ്റിംഗ്സ്",
    r"സൗണ്ട്\s*സെറ്റിങ്സ്",
]

_DECREASE_TERMS = [
    r"\bkurakk(?:u|oo|aan|an)\b",
    r"\bkuraykk(?:u|oo|aan|an)\b",
    r"\bkorakk(?:u|oo|aan|an)\b",
    r"\bkurach(?:u|oo)\b",
    r"\bdecrease\b",
    r"\breduce\b",
    r"\blower\b",
    r"\bdim\b",
    r"\bdown\b",
    r"\bmute\b",
    r"കുറയ്ക്ക(?:ൂ|ാൻ|ാം|ുക|ുക)",
    r"കുറക്ക(?:ൂ|ാൻ|ു)",
    r"കുറച്ച(?:ു|ൂ)",
    r"കുറയ്ക്",
]

_INCREASE_TERMS = [
    r"\bkoott(?:u|oo|aan|an)\b",
    r"\bkoot(?:u|oo|aan|an)\b",
    r"\bvardhippikk(?:u|oo)\b",
    r"\bincrease\b",
    r"\braise\b",
    r"\bbrighter\b",
    r"\blouder\b",
    r"\bup\b",
    r"കൂട്ട(?:ൂ|ാൻ|ാം|ു|ുക)",
    r"വർദ്ധിപ്പിക്ക(?:ൂ|ുക)",
]

_ENABLE_TERMS = [
    r"\bon\s+aakk(?:u|oo|aan|an)\b",
    r"\bon\s+cheyy(?:u|oo|aan|an)\b",
    r"\bturn\s+on\b",
    r"\bswitch\s+on\b",
    r"\benable\b",
    r"\bon\b",
    r"ഓൺ\s*ആക്ക(?:ൂ|ാൻ|ുക|ു)",
    r"ഓണാക്ക(?:ൂ|ാൻ|ുക|ു)",
    r"ഓൺ\s*ചെയ്യ(?:ൂ|ാൻ|ുക|ു)",
    r"ഓൺ",
]

_DISABLE_TERMS = [
    r"\boff\s+aakk(?:u|oo|aan|an)\b",
    r"\boff\s+cheyy(?:u|oo|aan|an)\b",
    r"\bturn\s+off\b",
    r"\bswitch\s+off\b",
    r"\bdisable\b",
    r"\boff\b",
    r"ഓഫ്\s*ആക്ക(?:ൂ|ാൻ|ുക|ു)",
    r"ഓഫാക്ക(?:ൂ|ാൻ|ുക|ു)",
    r"ഓഫ്\s*ചെയ്യ(?:ൂ|ാൻ|ുക|ു)",
    r"ഓഫ്",
]

_HIGH_BRIGHTNESS_COMPLAINT = [
    r"\bvalare\s+bright\b",
    r"\btoo\s+bright\b",
    r"\bover\s+bright\b",
    r"വളരെ\s*ബ്രൈറ്റ്",
    r"ഭയങ്കര\s*വെളിച്ചം",
    r"വെളിച്ചം\s*കൂടുതലാണ്",
]

_LOW_BRIGHTNESS_COMPLAINT = [
    r"\bvalare\s+(?:dark|dim)\b",
    r"\btoo\s+(?:dark|dim)\b",
    r"വളരെ\s*(?:ഇരുട്ട്|കുറവ്)",
    r"കാണാൻ\s*പറ്റുന്നില്ല",
]

_AMBIGUOUS_SCREEN_IMPROVE = [
    r"\bscreen\s+nannakk(?:u|oo)\b",
    r"സ്ക്രീൻ\s*നന്നാക്ക(?:ൂ|ു)",
]

_PERCENT_NUMBER_REGEX = re.compile(r"\b(\d{1,3})\s*%?")

_SARVAM_SYSTEM_PROMPT = """You are an intent classifier for a senior-citizen Malayalam & English code-mixed smartphone assistant.
Classify the user's request into a strict JSON object with these rules:
- setting must be one of: BRIGHTNESS, MEDIA_VOLUME, WIFI, BLUETOOTH, MOBILE_DATA, DISPLAY_SETTINGS, SOUND_SETTINGS, UNKNOWN.
- mode must be EXECUTE (do it directly), GUIDE (user asks how to / show me / teach me: e.g. 'kaanichu thaa', 'padippikku', 'engane'), or CLARIFY (ambiguous complaint or missing action).
- Distinguish 'settings kaanichu thaa' / 'open settings' (mode=EXECUTE, action=OPEN_SETTINGS) from '<action> kaanichu thaa' / 'padippikku' (mode=GUIDE).
- action must be one of: INCREASE, DECREASE, ENABLE, DISABLE, SET_VALUE, OPEN_SETTINGS, UNKNOWN.
- Never invent new settings, actions, or arbitrary commands.
- response_ml must be a short, polite, clear Malayalam sentence.
- If mode is CLARIFY, set requires_confirmation=true and provide clarification_ml in Malayalam."""

_SARVAM_JSON_SCHEMA = {
    "type": "object",
    "properties": {
        "intent": {
            "type": "string",
            "enum": ["CONTROL_DEVICE_SETTING", "CLARIFICATION_NEEDED", "UNSUPPORTED_REQUEST"],
        },
        "setting": {
            "type": "string",
            "enum": [s.value for s in DeviceSetting],
        },
        "mode": {
            "type": "string",
            "enum": [m.value for m in AssistanceMode],
        },
        "action": {
            "type": "string",
            "enum": [a.value for a in DeviceAction],
        },
        "amount": {
            "type": ["string", "null"],
            "enum": ["SMALL", "MODERATE", "LARGE", None],
        },
        "value": {
            "type": ["integer", "null"],
        },
        "confidence": {"type": "number"},
        "requires_confirmation": {"type": "boolean"},
        "clarification_ml": {"type": ["string", "null"]},
        "response_ml": {"type": "string"},
    },
    "required": [
        "intent",
        "setting",
        "mode",
        "action",
        "amount",
        "value",
        "confidence",
        "requires_confirmation",
        "clarification_ml",
        "response_ml",
    ],
    "additionalProperties": False,
}


def _matches_any(patterns: list[str], text: str) -> bool:
    return any(re.search(pattern, text, re.IGNORECASE) for pattern in patterns)


def validate_and_normalize_intent(
    *,
    intent_type: Literal["CONTROL_DEVICE_SETTING", "CLARIFICATION_NEEDED", "UNSUPPORTED_REQUEST"],
    setting: DeviceSetting,
    mode: AssistanceMode,
    action: DeviceAction,
    amount: Literal["SMALL", "MODERATE", "LARGE"] | None = None,
    value: int | None = None,
    confidence: float = 0.9,
    requires_confirmation: bool = False,
    clarification_ml: str | None = None,
    response_ml: str | None = None,
) -> tuple[StructuredIntent, str]:
    """Validate an intent against the Action Registry and fill canonical guidance metadata."""
    clamped_conf = max(0.0, min(1.0, float(confidence)))

    if mode == AssistanceMode.CLARIFY or intent_type == "CLARIFICATION_NEEDED":
        clarify_text = (clarification_ml or response_ml or DEFAULT_CLARIFY_ML).strip()
        return (
            StructuredIntent(
                intent="CLARIFICATION_NEEDED",
                setting=setting,
                mode=AssistanceMode.CLARIFY,
                action=action,
                action_id=None,
                parameters=CommandParameters(),
                confidence=clamped_conf,
                requires_confirmation=True,
                clarification_ml=clarify_text,
            ),
            clarify_text,
        )

    if intent_type == "UNSUPPORTED_REQUEST" or setting == DeviceSetting.UNKNOWN or action == DeviceAction.UNKNOWN:
        return (
            StructuredIntent(
                intent="UNSUPPORTED_REQUEST",
                setting=DeviceSetting.UNKNOWN,
                mode=AssistanceMode.CLARIFY,
                action=DeviceAction.UNKNOWN,
                action_id=None,
                parameters=CommandParameters(),
                confidence=clamped_conf,
                requires_confirmation=True,
                clarification_ml=UNSUPPORTED_REQUEST_ML,
            ),
            UNSUPPORTED_REQUEST_ML,
        )

    # Remap unsupported GUIDE combinations (e.g. MOBILE_DATA guide) to OPEN_SETTINGS EXECUTE safely.
    effective_mode = mode
    effective_action = action
    action_id = ACTION_REGISTRY_MAP.get((setting, effective_mode, effective_action))
    if action_id is None and effective_mode == AssistanceMode.GUIDE:
        fallback_exec = ACTION_REGISTRY_MAP.get((setting, AssistanceMode.EXECUTE, effective_action))
        if fallback_exec is not None:
            effective_mode = AssistanceMode.EXECUTE
            action_id = fallback_exec

    if action_id is None:
        return (
            StructuredIntent(
                intent="CLARIFICATION_NEEDED",
                setting=setting,
                mode=AssistanceMode.CLARIFY,
                action=DeviceAction.UNKNOWN,
                action_id=None,
                parameters=CommandParameters(),
                confidence=min(clamped_conf, 0.5),
                requires_confirmation=True,
                clarification_ml=DEFAULT_CLARIFY_ML,
            ),
            DEFAULT_CLARIFY_ML,
        )

    bounded_value: int | None = None
    if effective_action == DeviceAction.SET_VALUE and value is not None:
        bounded_value = max(0, min(100, int(value)))

    chosen_amount = amount
    if effective_action in {DeviceAction.INCREASE, DeviceAction.DECREASE} and chosen_amount is None:
        chosen_amount = "MODERATE"

    target: TargetElement | None = None
    interaction: GuidanceInteraction | None = None
    if effective_mode == AssistanceMode.GUIDE:
        target, interaction = GUIDANCE_TARGET_MAP.get(
            (setting, effective_action),
            (TargetElement.NONE, GuidanceInteraction.NONE),
        )

    final_response = (
        RESPONSE_ML_MAP.get((setting, effective_mode, effective_action))
        or (response_ml or "").strip()
        or "ശരി, ചെയ്യാം."
    )

    return (
        StructuredIntent(
            intent="CONTROL_DEVICE_SETTING",
            setting=setting,
            mode=effective_mode,
            action=effective_action,
            action_id=action_id,
            parameters=CommandParameters(
                amount=chosen_amount,
                value=bounded_value,
                target=target,
                interaction=interaction,
            ),
            confidence=clamped_conf,
            requires_confirmation=requires_confirmation,
            clarification_ml=None,
        ),
        final_response,
    )


class IntentService:
    """Hybrid intent service combining deterministic local rules with Sarvam-105B fallback."""

    def __init__(
        self,
        settings: Settings,
        http_client: httpx.AsyncClient | None = None,
    ) -> None:
        self._settings = settings
        self._http_client = http_client

    async def understand(self, transcript: str, language: str = "ml-IN") -> IntentResult:
        """Convert Malayalam/code-mixed transcript into a validated StructuredIntent."""
        rule_match = self._match_deterministic_rules(transcript)
        if rule_match is not None:
            return rule_match

        llm_match = await self._understand_with_sarvam_llm(transcript, language)
        if llm_match is not None:
            return llm_match

        intent, response_ml = validate_and_normalize_intent(
            intent_type="CLARIFICATION_NEEDED",
            setting=DeviceSetting.UNKNOWN,
            mode=AssistanceMode.CLARIFY,
            action=DeviceAction.UNKNOWN,
            confidence=0.25,
            requires_confirmation=True,
            clarification_ml=DEFAULT_CLARIFY_ML,
        )
        return IntentResult(intent=intent, response_ml=response_ml, source="FALLBACK")

    def _match_deterministic_rules(self, transcript: str) -> IntentResult | None:
        normalized = " ".join(transcript.strip().split())
        lower = normalized.lower()

        # Ambiguous complaints / unclear screen requests -> CLARIFY
        if _matches_any(_AMBIGUOUS_SCREEN_IMPROVE, lower):
            intent, response_ml = validate_and_normalize_intent(
                intent_type="CLARIFICATION_NEEDED",
                setting=DeviceSetting.UNKNOWN,
                mode=AssistanceMode.CLARIFY,
                action=DeviceAction.UNKNOWN,
                confidence=0.85,
                requires_confirmation=True,
                clarification_ml="സ്ക്രീനിന്റെ തെളിച്ചം കൂട്ടണോ കുറയ്ക്കണോ?",
            )
            return IntentResult(intent=intent, response_ml=response_ml, source="RULE_ENGINE")

        if _matches_any(_HIGH_BRIGHTNESS_COMPLAINT, lower) and not _matches_any(_DECREASE_TERMS, lower):
            intent, response_ml = validate_and_normalize_intent(
                intent_type="CLARIFICATION_NEEDED",
                setting=DeviceSetting.BRIGHTNESS,
                mode=AssistanceMode.CLARIFY,
                action=DeviceAction.DECREASE,
                confidence=0.85,
                requires_confirmation=True,
                clarification_ml="സ്ക്രീനിന്റെ തെളിച്ചം കുറയ്ക്കണോ?",
            )
            return IntentResult(intent=intent, response_ml=response_ml, source="RULE_ENGINE")

        if _matches_any(_LOW_BRIGHTNESS_COMPLAINT, lower) and not _matches_any(_INCREASE_TERMS, lower):
            intent, response_ml = validate_and_normalize_intent(
                intent_type="CLARIFICATION_NEEDED",
                setting=DeviceSetting.BRIGHTNESS,
                mode=AssistanceMode.CLARIFY,
                action=DeviceAction.INCREASE,
                confidence=0.82,
                requires_confirmation=True,
                clarification_ml="സ്ക്രീനിന്റെ തെളിച്ചം കൂട്ടണോ?",
            )
            return IntentResult(intent=intent, response_ml=response_ml, source="RULE_ENGINE")

        setting = self._detect_setting(lower)
        if setting is None:
            return None

        has_settings_word = _matches_any(_SHOW_SETTINGS_CUES, lower)
        has_open_verb = _matches_any(_OPEN_VERBS, lower)
        has_guide_cue = _matches_any(_GUIDE_CUES, lower)

        action = self._detect_action(lower, setting)

        # Explicitly asking to open settings (e.g. "Internet settings kaanichu thaa") -> EXECUTE OPEN_SETTINGS
        if setting in {
            DeviceSetting.DISPLAY_SETTINGS,
            DeviceSetting.SOUND_SETTINGS,
            DeviceSetting.MOBILE_DATA,
        } and (has_settings_word or has_open_verb):
            intent, response_ml = validate_and_normalize_intent(
                intent_type="CONTROL_DEVICE_SETTING",
                setting=setting,
                mode=AssistanceMode.EXECUTE,
                action=DeviceAction.OPEN_SETTINGS,
                confidence=0.95,
            )
            return IntentResult(intent=intent, response_ml=response_ml, source="RULE_ENGINE")

        if has_settings_word and action is None and setting in {DeviceSetting.WIFI, DeviceSetting.BLUETOOTH, DeviceSetting.BRIGHTNESS, DeviceSetting.MEDIA_VOLUME}:
            intent, response_ml = validate_and_normalize_intent(
                intent_type="CONTROL_DEVICE_SETTING",
                setting=setting,
                mode=AssistanceMode.EXECUTE,
                action=DeviceAction.OPEN_SETTINGS,
                confidence=0.94,
            )
            return IntentResult(intent=intent, response_ml=response_ml, source="RULE_ENGINE")

        # Setting mentioned with no clear action:
        # Only short-circuit to CLARIFY for very short utterances (e.g. "brightness");
        # longer sentences with unfamiliar verbs should fall through to Sarvam-105B.
        if action is None:
            if len(lower.split()) > 2:
                return None
            if setting == DeviceSetting.BRIGHTNESS:
                clarify_msg = "സ്ക്രീനിന്റെ തെളിച്ചം കൂട്ടണോ കുറയ്ക്കണോ?"
            elif setting == DeviceSetting.MEDIA_VOLUME:
                clarify_msg = "ശബ്ദം കൂട്ടണോ കുറയ്ക്കണോ?"
            elif setting == DeviceSetting.WIFI:
                clarify_msg = "വൈഫൈ ഓൺ ആക്കണോ ഓഫ് ആക്കണോ?"
            elif setting == DeviceSetting.BLUETOOTH:
                clarify_msg = "ബ്ലൂടൂത്ത് ഓൺ ആക്കണോ ഓഫ് ആക്കണോ?"
            else:
                clarify_msg = DEFAULT_CLARIFY_ML

            intent, response_ml = validate_and_normalize_intent(
                intent_type="CLARIFICATION_NEEDED",
                setting=setting,
                mode=AssistanceMode.CLARIFY,
                action=DeviceAction.UNKNOWN,
                confidence=0.75,
                requires_confirmation=True,
                clarification_ml=clarify_msg,
            )
            return IntentResult(intent=intent, response_ml=response_ml, source="RULE_ENGINE")

        # Determine numeric SET_VALUE if applicable
        value: int | None = None
        if action == DeviceAction.SET_VALUE:
            num_match = _PERCENT_NUMBER_REGEX.search(lower)
            if num_match is None:
                return None
            value = int(num_match.group(1))

        # Strict separation between EXECUTE and GUIDE
        mode = AssistanceMode.GUIDE if (has_guide_cue and not has_settings_word) else AssistanceMode.EXECUTE

        intent, response_ml = validate_and_normalize_intent(
            intent_type="CONTROL_DEVICE_SETTING",
            setting=setting,
            mode=mode,
            action=action,
            value=value,
            confidence=0.96,
        )
        return IntentResult(intent=intent, response_ml=response_ml, source="RULE_ENGINE")

    def _detect_setting(self, lower: str) -> DeviceSetting | None:
        if _matches_any(_DISPLAY_SETTINGS_TERMS, lower):
            return DeviceSetting.DISPLAY_SETTINGS
        if _matches_any(_SOUND_SETTINGS_TERMS, lower):
            return DeviceSetting.SOUND_SETTINGS
        if _matches_any(_BRIGHTNESS_TERMS, lower):
            return DeviceSetting.BRIGHTNESS
        if _matches_any(_VOLUME_TERMS, lower):
            return DeviceSetting.MEDIA_VOLUME
        if _matches_any(_WIFI_TERMS, lower):
            return DeviceSetting.WIFI
        if _matches_any(_BLUETOOTH_TERMS, lower):
            return DeviceSetting.BLUETOOTH
        if _matches_any(_INTERNET_DATA_TERMS, lower):
            return DeviceSetting.MOBILE_DATA
        return None

    def _detect_action(self, lower: str, setting: DeviceSetting) -> DeviceAction | None:
        if setting in {DeviceSetting.BRIGHTNESS, DeviceSetting.MEDIA_VOLUME}:
            if _matches_any(_DECREASE_TERMS, lower):
                return DeviceAction.DECREASE
            if _matches_any(_INCREASE_TERMS, lower):
                return DeviceAction.INCREASE
            if _PERCENT_NUMBER_REGEX.search(lower):
                return DeviceAction.SET_VALUE
            return None

        if setting in {DeviceSetting.WIFI, DeviceSetting.BLUETOOTH, DeviceSetting.MOBILE_DATA}:
            if _matches_any(_DISABLE_TERMS, lower):
                return DeviceAction.DISABLE
            if _matches_any(_ENABLE_TERMS, lower):
                return DeviceAction.ENABLE
            if _matches_any(_SHOW_SETTINGS_CUES, lower) or _matches_any(_OPEN_VERBS, lower):
                return DeviceAction.OPEN_SETTINGS
            return None

        return DeviceAction.OPEN_SETTINGS

    async def _understand_with_sarvam_llm(
        self,
        transcript: str,
        language: str,
    ) -> IntentResult | None:
        api_key = self._settings.get_sarvam_api_key()
        if not api_key:
            return None

        url = f"{self._settings.sarvam_base_url.rstrip('/')}/v1/chat/completions"
        headers = {
            "api-subscription-key": api_key,
            "Content-Type": "application/json",
        }
        payload = {
            "model": self._settings.sarvam_llm_model,
            "temperature": 0.1,
            "messages": [
                {"role": "system", "content": _SARVAM_SYSTEM_PROMPT},
                {
                    "role": "user",
                    "content": f"Language: {language}\nUser utterance: {transcript}",
                },
            ],
            "response_format": {
                "type": "json_schema",
                "json_schema": {
                    "name": "voice_command_intent",
                    "strict": True,
                    "schema": _SARVAM_JSON_SCHEMA,
                },
            },
        }

        try:
            response = await self._post_json(url, headers, payload)
        except httpx.HTTPError:
            return None

        if response.status_code >= 400:
            return None

        try:
            data = response.json()
            raw_content = data["choices"][0]["message"]["content"]
            parsed = json.loads(raw_content)
        except (KeyError, IndexError, TypeError, ValueError):
            return None

        try:
            intent_type = parsed["intent"]
            setting = DeviceSetting(parsed["setting"])
            mode = AssistanceMode(parsed["mode"])
            action = DeviceAction(parsed["action"])
            amount = parsed.get("amount")
            value = parsed.get("value")
            confidence = float(parsed.get("confidence", 0.7))
            requires_confirmation = bool(parsed.get("requires_confirmation", False))
            clarification_ml = parsed.get("clarification_ml")
            response_ml = parsed.get("response_ml")
        except (KeyError, ValueError, TypeError):
            return None

        structured, final_ml = validate_and_normalize_intent(
            intent_type=intent_type,
            setting=setting,
            mode=mode,
            action=action,
            amount=amount,
            value=value,
            confidence=confidence,
            requires_confirmation=requires_confirmation,
            clarification_ml=clarification_ml,
            response_ml=response_ml,
        )
        return IntentResult(
            intent=structured,
            response_ml=final_ml,
            source="SARVAM_105B",
        )

    async def _post_json(
        self,
        url: str,
        headers: dict[str, str],
        body: dict[str, object],
    ) -> httpx.Response:
        if self._http_client is not None:
            return await self._http_client.post(
                url,
                headers=headers,
                json=body,
                timeout=self._settings.sarvam_timeout_seconds,
            )
        async with httpx.AsyncClient(timeout=self._settings.sarvam_timeout_seconds) as client:
            return await client.post(url, headers=headers, json=body)
