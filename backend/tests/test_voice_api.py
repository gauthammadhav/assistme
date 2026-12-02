"""FastAPI endpoint tests for health, transcribe, understand, speak, and security."""

import base64
import io
import unittest
import wave

from fastapi.testclient import TestClient
import httpx
from pydantic import SecretStr

from app.api.voice_routes import get_stt_service, get_tts_service
from app.core.config import Settings, get_settings
from app.core.security import rate_limiter
from app.main import create_app
from app.services.sarvam_stt import SarvamSTTService
from app.services.sarvam_tts import SarvamTTSService


def _make_wav_bytes(duration_seconds: float = 0.5, sample_rate: int = 16000) -> bytes:
    buf = io.BytesIO()
    num_frames = int(duration_seconds * sample_rate)
    with wave.open(buf, "wb") as wav_file:
        wav_file.setnchannels(1)
        wav_file.setsampwidth(2)
        wav_file.setframerate(sample_rate)
        wav_file.writeframes(b"\x00\x00" * num_frames)
    return buf.getvalue()


class VoiceApiTests(unittest.TestCase):
    """End-to-end FastAPI route verification using mocked Sarvam HTTP transports."""

    def setUp(self) -> None:
        rate_limiter.reset()
        self.app = create_app()
        self.settings = Settings(
            sarvam_api_key=SecretStr("test-sarvam-key"),
            rate_limit_requests=10,
            rate_limit_window_seconds=60,
        )
        self.app.dependency_overrides[get_settings] = lambda: self.settings

    def tearDown(self) -> None:
        self.app.dependency_overrides.clear()

    def test_health_does_not_leak_api_key(self) -> None:
        with TestClient(self.app) as client:
            resp = client.get("/api/v1/health")
        self.assertEqual(resp.status_code, 200)
        data = resp.json()
        self.assertEqual(data["status"], "OK")
        self.assertTrue(data["sarvam_configured"])
        self.assertEqual(data["models"]["stt"], "saaras:v4")
        self.assertEqual(data["models"]["llm"], "sarvam-105b")
        self.assertEqual(data["models"]["tts"], "bulbul:v3")
        self.assertNotIn("test-sarvam-key", resp.text)

    def test_transcribe_success_and_validation_guards(self) -> None:
        def stt_handler(request: httpx.Request) -> httpx.Response:
            self.assertEqual(request.url.path, "/speech-to-text")
            self.assertEqual(request.headers.get("api-subscription-key"), "test-sarvam-key")
            return httpx.Response(
                200,
                json={
                    "request_id": "sarvam-req-1",
                    "transcript": "ബ്രൈറ്റ്നസ് കുറയ്ക്കൂ",
                    "language_code": "ml-IN",
                },
            )

        mock_client = httpx.AsyncClient(transport=httpx.MockTransport(stt_handler))
        self.app.dependency_overrides[get_stt_service] = lambda: SarvamSTTService(
            settings=self.settings, http_client=mock_client
        )

        wav_bytes = _make_wav_bytes(0.5)
        with TestClient(self.app) as client:
            ok_resp = client.post(
                "/api/v1/voice/transcribe",
                files={"file": ("voice.wav", wav_bytes, "audio/wav")},
                data={"language": "ml-IN", "mode": "transcribe"},
            )
            self.assertEqual(ok_resp.status_code, 200)
            self.assertEqual(ok_resp.json()["transcript"], "ബ്രൈറ്റ്നസ് കുറയ്ക്കൂ")
            self.assertEqual(ok_resp.json()["mode"], "transcribe")

            empty_resp = client.post(
                "/api/v1/voice/transcribe",
                files={"file": ("empty.wav", b"", "audio/wav")},
            )
            self.assertEqual(empty_resp.status_code, 400)
            self.assertEqual(empty_resp.json()["detail"]["code"], "EMPTY_AUDIO")

            bad_ext_resp = client.post(
                "/api/v1/voice/transcribe",
                files={"file": ("notes.txt", b"hello", "text/plain")},
            )
            self.assertEqual(bad_ext_resp.status_code, 415)

            too_long_wav = _make_wav_bytes(duration_seconds=31.0, sample_rate=8000)
            long_resp = client.post(
                "/api/v1/voice/transcribe",
                files={"file": ("long.wav", too_long_wav, "audio/wav")},
            )
            self.assertEqual(long_resp.status_code, 400)
            self.assertEqual(long_resp.json()["detail"]["code"], "AUDIO_TOO_LONG")

    def test_understand_endpoint(self) -> None:
        with TestClient(self.app) as client:
            resp = client.post(
                "/api/v1/voice/understand",
                json={
                    "transcript": "Brightness kurakkan kaanichu thaa",
                    "language": "ml-IN",
                },
            )
        self.assertEqual(resp.status_code, 200)
        data = resp.json()
        self.assertEqual(data["source"], "RULE_ENGINE")
        self.assertEqual(data["intent"]["setting"], "BRIGHTNESS")
        self.assertEqual(data["intent"]["mode"], "GUIDE")
        self.assertEqual(data["intent"]["action"], "DECREASE")
        self.assertEqual(data["intent"]["action_id"], "GUIDE_BRIGHTNESS_DECREASE")

    def test_speak_endpoint_bulbul_v3(self) -> None:
        fake_audio = base64.b64encode(_make_wav_bytes(0.2)).decode("ascii")

        def tts_handler(request: httpx.Request) -> httpx.Response:
            self.assertEqual(request.url.path, "/text-to-speech")
            self.assertEqual(request.headers.get("api-subscription-key"), "test-sarvam-key")
            return httpx.Response(200, json={"audios": [fake_audio]})

        mock_client = httpx.AsyncClient(transport=httpx.MockTransport(tts_handler))
        self.app.dependency_overrides[get_tts_service] = lambda: SarvamTTSService(
            settings=self.settings, http_client=mock_client
        )

        with TestClient(self.app) as client:
            resp = client.post(
                "/api/v1/voice/speak",
                json={
                    "text": "ശരി, സ്ക്രീനിന്റെ തെളിച്ചം കുറയ്ക്കാം.",
                    "language_code": "ml-IN",
                    "speaker": "unknown_speaker",
                },
            )
        self.assertEqual(resp.status_code, 200)
        data = resp.json()
        self.assertEqual(data["audio_format"], "wav")
        self.assertEqual(data["audio_base64"], fake_audio)
        self.assertEqual(data["speaker"], "shubh")

    def test_optional_app_token_and_rate_limit(self) -> None:
        secured_settings = Settings(
            sarvam_api_key=SecretStr("test-sarvam-key"),
            backend_api_token=SecretStr("mobile-gateway-token"),
            rate_limit_requests=3,
            rate_limit_window_seconds=60,
        )
        self.app.dependency_overrides[get_settings] = lambda: secured_settings

        with TestClient(self.app) as client:
            unauth = client.post(
                "/api/v1/voice/understand",
                json={"transcript": "Brightness kurakku"},
            )
            self.assertEqual(unauth.status_code, 401)

            ok1 = client.post(
                "/api/v1/voice/understand",
                headers={"X-App-Token": "mobile-gateway-token"},
                json={"transcript": "Brightness kurakku"},
            )
            self.assertEqual(ok1.status_code, 200)

            ok2 = client.post(
                "/api/v1/voice/understand",
                headers={"X-App-Token": "mobile-gateway-token"},
                json={"transcript": "Brightness koottu"},
            )
            self.assertEqual(ok2.status_code, 200)

            limited = client.post(
                "/api/v1/voice/understand",
                headers={"X-App-Token": "mobile-gateway-token"},
                json={"transcript": "Volume kurakku"},
            )
            self.assertEqual(limited.status_code, 429)


if __name__ == "__main__":
    unittest.main()
