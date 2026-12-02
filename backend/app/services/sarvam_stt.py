"""Sarvam Saaras v4 speech-to-text gateway service."""

from typing import Literal

import httpx

from app.core.config import Settings
from app.services.errors import SarvamGatewayError


class SarvamSTTService:
    """Calls Sarvam Saaras v4 REST endpoint without persisting audio or transcripts."""

    def __init__(
        self,
        settings: Settings,
        http_client: httpx.AsyncClient | None = None,
    ) -> None:
        self._settings = settings
        self._http_client = http_client

    async def transcribe(
        self,
        audio_bytes: bytes,
        filename: str,
        content_type: str,
        language_code: str = "ml-IN",
        mode: Literal["transcribe", "codemix", "verbatim", "translit", "translate"] | None = None,
    ) -> tuple[str, str, str]:
        """Transcribe audio via Saaras v4 and return (transcript, language_code, mode)."""
        api_key = self._settings.get_sarvam_api_key()
        if not api_key:
            raise SarvamGatewayError(
                status_code=503,
                code="SARVAM_NOT_CONFIGURED",
                message_ml="വോയ്സ് സേവനം ഇപ്പോൾ ലഭ്യമല്ല. ദയവായി സെർവർ ക്രമീകരണം പരിശോധിക്കൂ.",
                detail="SARVAM_API_KEY is missing.",
            )

        selected_mode = mode or self._settings.sarvam_stt_mode
        url = f"{self._settings.sarvam_base_url.rstrip('/')}/speech-to-text"
        headers = {"api-subscription-key": api_key}
        form_data = {
            "model": self._settings.sarvam_stt_model,
            "mode": selected_mode,
            "language_code": language_code,
        }
        files = {
            "file": (filename, audio_bytes, content_type),
        }

        try:
            response = await self._post_multipart(url, headers, form_data, files)
        except httpx.TimeoutException as exc:
            raise SarvamGatewayError(
                status_code=504,
                code="STT_TIMEOUT",
                message_ml="ശബ്ദം തിരിച്ചറിയാൻ സമയം കൂടുതലെടുക്കുന്നു. ദയവായി വീണ്ടും ശ്രമിക്കൂ.",
            ) from exc
        except httpx.HTTPError as exc:
            raise SarvamGatewayError(
                status_code=502,
                code="STT_NETWORK_ERROR",
                message_ml="സെർവറുമായി ബന്ധപ്പെടാൻ കഴിഞ്ഞില്ല. ഇന്റർനെറ്റ് പരിശോധിക്കൂ.",
            ) from exc

        if response.status_code >= 400:
            raise SarvamGatewayError(
                status_code=502 if response.status_code >= 500 else 400,
                code="STT_UPSTREAM_ERROR",
                message_ml="ശബ്ദം തിരിച്ചറിയാൻ കഴിഞ്ഞില്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ.",
                detail=f"Sarvam STT returned HTTP {response.status_code}",
            )

        try:
            payload = response.json()
        except ValueError as exc:
            raise SarvamGatewayError(
                status_code=502,
                code="STT_INVALID_RESPONSE",
                message_ml="സെർവറിൽ നിന്ന് ശരിയായ മറുപടി ലഭിച്ചില്ല.",
            ) from exc

        transcript = str(payload.get("transcript", "")).strip()
        if not transcript:
            raise SarvamGatewayError(
                status_code=422,
                code="EMPTY_TRANSCRIPT",
                message_ml="പറഞ്ഞത് വ്യക്തമായില്ല. ദയവായി കുറച്ചുകൂടി വ്യക്തമായി സംസാരിക്കൂ.",
            )

        detected_lang = str(payload.get("language_code") or language_code).strip()
        return transcript, detected_lang, selected_mode

    async def _post_multipart(
        self,
        url: str,
        headers: dict[str, str],
        data: dict[str, str],
        files: dict[str, tuple[str, bytes, str]],
    ) -> httpx.Response:
        if self._http_client is not None:
            return await self._http_client.post(
                url,
                headers=headers,
                data=data,
                files=files,
                timeout=self._settings.sarvam_timeout_seconds,
            )
        async with httpx.AsyncClient(timeout=self._settings.sarvam_timeout_seconds) as client:
            return await client.post(url, headers=headers, data=data, files=files)
