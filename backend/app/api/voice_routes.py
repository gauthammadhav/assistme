"""Voice Assistant API routes: health, transcribe, understand, speak."""

import time
from typing import Literal
import uuid

from fastapi import APIRouter, Depends, File, Form, HTTPException, Request, UploadFile

from app.core.config import Settings, get_settings
from app.core.logging import configure_logging, log_voice_event
from app.core.security import (
    enforce_rate_limit,
    validate_audio_upload,
    verify_app_token,
)
from app.schemas.voice_request import SpeakRequest, UnderstandRequest
from app.schemas.voice_response import (
    HealthModels,
    HealthResponse,
    SpeakResponse,
    TranscribeResponse,
    UnderstandResponse,
)
from app.services.errors import SarvamGatewayError
from app.services.intent_service import IntentService
from app.services.sarvam_stt import SarvamSTTService
from app.services.sarvam_tts import SarvamTTSService

router = APIRouter(prefix="/api/v1", tags=["voice"])
logger = configure_logging()


def _get_http_client(request: Request):
    return getattr(request.app.state, "http_client", None)


def get_stt_service(
    request: Request,
    settings: Settings = Depends(get_settings),
) -> SarvamSTTService:
    return SarvamSTTService(settings=settings, http_client=_get_http_client(request))


def get_intent_service(
    request: Request,
    settings: Settings = Depends(get_settings),
) -> IntentService:
    return IntentService(settings=settings, http_client=_get_http_client(request))


def get_tts_service(
    request: Request,
    settings: Settings = Depends(get_settings),
) -> SarvamTTSService:
    return SarvamTTSService(settings=settings, http_client=_get_http_client(request))


@router.get("/health", response_model=HealthResponse)
async def health_check(settings: Settings = Depends(get_settings)) -> HealthResponse:
    """Return service health and Sarvam configuration status (never exposes keys)."""
    return HealthResponse(
        status="OK",
        service=settings.app_name,
        version=settings.app_version,
        sarvam_configured=settings.get_sarvam_api_key() is not None,
        models=HealthModels(
            stt=settings.sarvam_stt_model,
            llm=settings.sarvam_llm_model,
            tts=settings.sarvam_tts_model,
        ),
    )


@router.post(
    "/voice/transcribe",
    response_model=TranscribeResponse,
    dependencies=[Depends(enforce_rate_limit), Depends(verify_app_token)],
)
async def transcribe_audio(
    file: UploadFile = File(...),
    language: str = Form(default="ml-IN"),
    mode: Literal["transcribe", "codemix", "verbatim", "translit", "translate"] | None = Form(default=None),
    request_id: str | None = Form(default=None),
    settings: Settings = Depends(get_settings),
    stt_service: SarvamSTTService = Depends(get_stt_service),
) -> TranscribeResponse:
    """Transcribe short Malayalam/code-mixed audio via Sarvam Saaras v4."""
    req_id = (request_id or "").strip() or str(uuid.uuid4())
    start = time.monotonic()

    audio_bytes = await file.read()
    await file.close()

    filename, content_type = validate_audio_upload(
        audio_bytes=audio_bytes,
        filename=file.filename,
        content_type=file.content_type,
        settings=settings,
    )

    try:
        transcript, detected_lang, used_mode = await stt_service.transcribe(
            audio_bytes=audio_bytes,
            filename=filename,
            content_type=content_type,
            language_code=language,
            mode=mode,
        )
    except SarvamGatewayError as exc:
        log_voice_event(
            logger,
            event="stt_error",
            request_id=req_id,
            code=exc.code,
            status=exc.status_code,
        )
        raise HTTPException(
            status_code=exc.status_code,
            detail={"code": exc.code, "message_ml": exc.message_ml},
        ) from exc

    elapsed_ms = int((time.monotonic() - start) * 1000)
    log_voice_event(
        logger,
        event="stt_success",
        request_id=req_id,
        mode=used_mode,
        language=detected_lang,
        elapsed_ms=elapsed_ms,
    )

    return TranscribeResponse(
        request_id=req_id,
        transcript=transcript,
        language=detected_lang,
        mode=used_mode,
        status="SUCCESS",
    )


@router.post(
    "/voice/understand",
    response_model=UnderstandResponse,
    dependencies=[Depends(enforce_rate_limit), Depends(verify_app_token)],
)
async def understand_transcript(
    payload: UnderstandRequest,
    intent_service: IntentService = Depends(get_intent_service),
) -> UnderstandResponse:
    """Convert a Malayalam/code-mixed transcript into a validated structured intent."""
    req_id = (payload.request_id or "").strip() or str(uuid.uuid4())
    command_id = str(uuid.uuid4())
    start = time.monotonic()

    result = await intent_service.understand(
        transcript=payload.transcript,
        language=payload.language,
    )

    elapsed_ms = int((time.monotonic() - start) * 1000)
    log_voice_event(
        logger,
        event="intent_resolved",
        request_id=req_id,
        command_id=command_id,
        source=result.source,
        setting=result.intent.setting.value,
        mode=result.intent.mode.value,
        action=result.intent.action.value,
        action_id=result.intent.action_id.value if result.intent.action_id else "NONE",
        elapsed_ms=elapsed_ms,
    )

    return UnderstandResponse(
        request_id=req_id,
        command_id=command_id,
        transcript=payload.transcript,
        language=payload.language,
        intent=result.intent,
        response_ml=result.response_ml,
        source=result.source,
    )


@router.post(
    "/voice/speak",
    response_model=SpeakResponse,
    dependencies=[Depends(enforce_rate_limit), Depends(verify_app_token)],
)
async def speak_malayalam(
    payload: SpeakRequest,
    settings: Settings = Depends(get_settings),
    tts_service: SarvamTTSService = Depends(get_tts_service),
) -> SpeakResponse:
    """Synthesize Malayalam speech audio via Sarvam Bulbul v3."""
    if len(payload.text) > settings.max_tts_chars:
        raise HTTPException(
            status_code=400,
            detail={
                "code": "TTS_TEXT_TOO_LONG",
                "message_ml": "സന്ദേശം വളരെ വലുതാണ്.",
            },
        )

    req_id = (payload.request_id or "").strip() or str(uuid.uuid4())
    start = time.monotonic()

    try:
        audio_b64, audio_fmt, speaker = await tts_service.speak(
            text=payload.text,
            language_code=payload.language_code,
            speaker=payload.speaker,
            pace=payload.pace,
        )
    except SarvamGatewayError as exc:
        log_voice_event(
            logger,
            event="tts_error",
            request_id=req_id,
            code=exc.code,
            status=exc.status_code,
        )
        raise HTTPException(
            status_code=exc.status_code,
            detail={"code": exc.code, "message_ml": exc.message_ml},
        ) from exc

    elapsed_ms = int((time.monotonic() - start) * 1000)
    log_voice_event(
        logger,
        event="tts_success",
        request_id=req_id,
        language=payload.language_code,
        speaker=speaker,
        elapsed_ms=elapsed_ms,
    )

    return SpeakResponse(
        request_id=req_id,
        audio_format="wav" if audio_fmt == "wav" else "wav",
        audio_base64=audio_b64,
        language_code=payload.language_code,
        speaker=speaker,
    )
