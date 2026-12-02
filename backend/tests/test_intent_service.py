"""Tests for the hybrid Malayalam/code-mixed intent engine."""

import json
import unittest

import httpx
from pydantic import SecretStr

from app.core.config import Settings
from app.schemas.intent_schema import (
    ActionId,
    AssistanceMode,
    DeviceAction,
    DeviceSetting,
    GuidanceInteraction,
    TargetElement,
)
from app.services.intent_service import IntentService, validate_and_normalize_intent


class IntentServiceTests(unittest.IsolatedAsyncioTestCase):
    """Verify deterministic rules, EXECUTE/GUIDE/CLARIFY split, and Sarvam-105B fallback."""

    def setUp(self) -> None:
        self.settings = Settings(sarvam_api_key=None)
        self.service = IntentService(settings=self.settings)

    async def test_brightness_execute_commands(self) -> None:
        dec = await self.service.understand("Brightness kurakku")
        self.assertEqual(dec.source, "RULE_ENGINE")
        self.assertEqual(dec.intent.setting, DeviceSetting.BRIGHTNESS)
        self.assertEqual(dec.intent.mode, AssistanceMode.EXECUTE)
        self.assertEqual(dec.intent.action, DeviceAction.DECREASE)
        self.assertEqual(dec.intent.action_id, ActionId.DECREASE_BRIGHTNESS)

        inc = await self.service.understand("Brightness koottu")
        self.assertEqual(inc.intent.setting, DeviceSetting.BRIGHTNESS)
        self.assertEqual(inc.intent.mode, AssistanceMode.EXECUTE)
        self.assertEqual(inc.intent.action, DeviceAction.INCREASE)
        self.assertEqual(inc.intent.action_id, ActionId.INCREASE_BRIGHTNESS)

    async def test_brightness_guide_commands_malayalam_and_manglish(self) -> None:
        manglish = await self.service.understand("Brightness kurakkan kaanichu thaa")
        self.assertEqual(manglish.intent.setting, DeviceSetting.BRIGHTNESS)
        self.assertEqual(manglish.intent.mode, AssistanceMode.GUIDE)
        self.assertEqual(manglish.intent.action, DeviceAction.DECREASE)
        self.assertEqual(manglish.intent.action_id, ActionId.GUIDE_BRIGHTNESS_DECREASE)
        self.assertEqual(manglish.intent.parameters.target, TargetElement.BRIGHTNESS_SLIDER)
        self.assertEqual(manglish.intent.parameters.interaction, GuidanceInteraction.DRAG_LEFT)

        malayalam = await self.service.understand("ബ്രൈറ്റ്നസ് കുറയ്ക്കാൻ കാണിച്ചു തരാമോ?")
        self.assertEqual(malayalam.intent.setting, DeviceSetting.BRIGHTNESS)
        self.assertEqual(malayalam.intent.mode, AssistanceMode.GUIDE)
        self.assertEqual(malayalam.intent.action, DeviceAction.DECREASE)
        self.assertEqual(malayalam.intent.action_id, ActionId.GUIDE_BRIGHTNESS_DECREASE)

    async def test_clarify_ambiguous_requests(self) -> None:
        bright = await self.service.understand("Screen valare bright aanu")
        self.assertEqual(bright.intent.mode, AssistanceMode.CLARIFY)
        self.assertEqual(bright.intent.setting, DeviceSetting.BRIGHTNESS)
        self.assertTrue(bright.intent.requires_confirmation)
        self.assertIsNone(bright.intent.action_id)

        generic = await self.service.understand("Screen nannakku")
        self.assertEqual(generic.intent.mode, AssistanceMode.CLARIFY)
        self.assertEqual(generic.intent.setting, DeviceSetting.UNKNOWN)
        self.assertTrue(generic.intent.requires_confirmation)

    async def test_volume_wifi_bluetooth_and_internet_settings(self) -> None:
        vol = await self.service.understand("Volume kurachu thaa")
        self.assertEqual(vol.intent.setting, DeviceSetting.MEDIA_VOLUME)
        self.assertEqual(vol.intent.mode, AssistanceMode.EXECUTE)
        self.assertEqual(vol.intent.action_id, ActionId.DECREASE_MEDIA_VOLUME)

        wifi_exec = await self.service.understand("Wi-Fi on aakku")
        self.assertEqual(wifi_exec.intent.setting, DeviceSetting.WIFI)
        self.assertEqual(wifi_exec.intent.mode, AssistanceMode.EXECUTE)
        self.assertEqual(wifi_exec.intent.action_id, ActionId.ENABLE_WIFI)

        wifi_guide = await self.service.understand("Wi-Fi on aakkan padippikku")
        self.assertEqual(wifi_guide.intent.setting, DeviceSetting.WIFI)
        self.assertEqual(wifi_guide.intent.mode, AssistanceMode.GUIDE)
        self.assertEqual(wifi_guide.intent.action_id, ActionId.GUIDE_WIFI_ENABLE)
        self.assertEqual(wifi_guide.intent.parameters.target, TargetElement.WIFI_TOGGLE)
        self.assertEqual(wifi_guide.intent.parameters.interaction, GuidanceInteraction.TAP)

        bt = await self.service.understand("Bluetooth on cheyyu")
        self.assertEqual(bt.intent.setting, DeviceSetting.BLUETOOTH)
        self.assertEqual(bt.intent.mode, AssistanceMode.EXECUTE)
        self.assertEqual(bt.intent.action_id, ActionId.ENABLE_BLUETOOTH)

        internet = await self.service.understand("Internet settings kaanichu thaa")
        self.assertEqual(internet.intent.setting, DeviceSetting.MOBILE_DATA)
        self.assertEqual(internet.intent.mode, AssistanceMode.EXECUTE)
        self.assertEqual(internet.intent.action, DeviceAction.OPEN_SETTINGS)
        self.assertEqual(internet.intent.action_id, ActionId.OPEN_INTERNET_SETTINGS)

    async def test_sarvam_105b_fallback_for_novel_utterance(self) -> None:
        captured_headers: dict[str, str] = {}

        def handler(request: httpx.Request) -> httpx.Response:
            captured_headers.update(dict(request.headers))
            body = json.loads(request.content.decode("utf-8"))
            self.assertEqual(body["model"], "sarvam-105b")
            self.assertEqual(body["response_format"]["type"], "json_schema")
            return httpx.Response(
                200,
                json={
                    "choices": [
                        {
                            "message": {
                                "content": json.dumps(
                                    {
                                        "intent": "CONTROL_DEVICE_SETTING",
                                        "setting": "MEDIA_VOLUME",
                                        "mode": "EXECUTE",
                                        "action": "INCREASE",
                                        "amount": "MODERATE",
                                        "value": None,
                                        "confidence": 0.91,
                                        "requires_confirmation": False,
                                        "clarification_ml": None,
                                        "response_ml": "ശരി, ശബ്ദം കൂട്ടാം.",
                                    }
                                )
                            }
                        }
                    ]
                },
            )

        client = httpx.AsyncClient(transport=httpx.MockTransport(handler))
        settings = Settings(sarvam_api_key=SecretStr("test-secret-key"))
        service = IntentService(settings=settings, http_client=client)

        res = await service.understand("പാട്ട് കേൾക്കാൻ ശബ്ദം ഒരല്പം ഉയർത്താമോ?")
        await client.aclose()

        self.assertEqual(captured_headers.get("api-subscription-key"), "test-secret-key")
        self.assertEqual(res.source, "SARVAM_105B")
        self.assertEqual(res.intent.action_id, ActionId.INCREASE_MEDIA_VOLUME)

    async def test_validation_blocks_invalid_setting_action_pair(self) -> None:
        structured, _ = validate_and_normalize_intent(
            intent_type="CONTROL_DEVICE_SETTING",
            setting=DeviceSetting.BRIGHTNESS,
            mode=AssistanceMode.EXECUTE,
            action=DeviceAction.ENABLE,
            confidence=0.9,
        )
        self.assertEqual(structured.mode, AssistanceMode.CLARIFY)
        self.assertIsNone(structured.action_id)
        self.assertTrue(structured.requires_confirmation)


if __name__ == "__main__":
    unittest.main()
