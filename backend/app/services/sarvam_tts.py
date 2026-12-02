"""Sarvam Bulbul v3 Malayalam text-to-speech gateway service."""

import httpx

from app.core.config import Settings
from app.services.errors import SarvamGatewayError

# Verified classic speaker IDs documented for Sarvam bulbul:v3.
BULBUL_V3_SPEAKERS = {
    "shubh",
    "aditya",
    "ritu",
    "priya",
    "neha",
    "rahul",
    "pooja",
    "rohan",
    "simran",
    "kavya",
    "amit",
    "dev",
    "ishita",
    "shreya",
    "ratan",
    "varun",
    "manan",
    "sumit",
    "roopa",
    "kabir",
    "aayan",
    "ashutosh",
    "advait",
}


class SarvamTTSService:
    """Synthesizes short, friendly Malayalam audio via Sarvam Bulbul v3."""

    def __init__(
        self,
        settings: Settings,
        http_client: httpx.AsyncClient | None = None,
    ) -> None:
        self._settings = settings
        self._http_client = http_client

    async def speak(
        self,
        text: str,
        language_code: str = "ml-IN",
        speaker: str | None = None,
        pace: float = 0.95,
    ) -> tuple[str, str, str]:
        """Convert text to base64 WAV audio via Bulbul v3; returns (audio_base64, format, speaker)."""
        api_key = self._settings.get_sarvam_api_key()
        if not api_key:
            raise SarvamGatewayError(
                status_code=503,
                code="SARVAM_NOT_CONFIGURED",
                message_ml="ശബ്ദ മറുപടി ഇപ്പോൾ ലഭ്യമല്ല.",
                detail="SARVAM_API_KEY is missing.",
            )

        chosen_speaker = (speaker or self._settings.sarvam_tts_speaker).strip().lower()
        if chosen_speaker not in BULBUL_V3_SPEAKERS:
            chosen_speaker = "shubh"

        url = f"{self._settings.sarvam_base_url.rstrip('/')}/text-to-speech"
        headers = {
            "api-subscription-key": api_key,
            "Content-Type": "application/json",
        }
        body = {
            "text": text,
            "target_language_code": language_code,
            "model": self._settings.sarvam_tts_model,
            "speaker": chosen_speaker,
            "pace": pace,
            "output_audio_codec": "wav",
        }

        try:
            response = await self._post_json(url, headers, body)
        except httpx.TimeoutException as exc:
            raise SarvamGatewayError(
                status_code=504,
                code="TTS_TIMEOUT",
                message_ml="ശബ്ദ മറുപടി തയ്യാറാക്കാൻ സമയമെടുക്കുന്നു.",
            ) from exc
        except httpx.HTTPError as exc:
            raise SarvamGatewayError(
                status_code=502,
                code="TTS_NETWORK_ERROR",
                message_ml="ശബ്ദ മറുപടി ലഭിക്കാൻ കഴിഞ്ഞില്ല.",
            ) from exc

        if response.status_code >= 400:
            raise SarvamGatewayError(
                status_code=502 if response.status_code >= 500 else 400,
                code="TTS_UPSTREAM_ERROR",
                message_ml="ശബ്ദ മറുപടി തയ്യാറാക്കാൻ കഴിഞ്ഞില്ല.",
                detail=f"Sarvam TTS returned HTTP {response.status_code}",
            )

        try:
            payload = response.json()
        except ValueError as exc:
            raise SarvamGatewayError(
                status_code=502,
                code="TTS_INVALID_RESPONSE",
                message_ml="ശബ്ദ മറുപടി വായിക്കാൻ കഴിഞ്ഞില്ല.",
            ) from exc

        audios = payload.get("audios")
        if not isinstance(audios, list) or not audios or not isinstance(audios[0], str) or not audios[0].strip():
            raise SarvamGatewayError(
                status_code=502,
                code="TTS_EMPTY_AUDIO",
                message_ml="ശബ്ദ മറുപടി ലഭിച്ചില്ല.",
            )

        return audios[0].strip(), "wav", chosen_speaker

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
