"""Response schemas for voice endpoints."""

from typing import Literal

from pydantic import BaseModel, ConfigDict

from app.schemas.intent_schema import StructuredIntent


class HealthModels(BaseModel):
    """Configured Sarvam model identifiers."""

    model_config = ConfigDict(extra="forbid")

    stt: str
    llm: str
    tts: str


class HealthResponse(BaseModel):
    """Backend health check response."""

    model_config = ConfigDict(extra="forbid")

    status: Literal["OK"]
    service: str
    version: str
    sarvam_configured: bool
    models: HealthModels


class TranscribeResponse(BaseModel):
    """Speech-to-text response returned to the mobile app."""

    model_config = ConfigDict(extra="forbid")

    request_id: str
    transcript: str
    language: str
    mode: str
    status: Literal["SUCCESS"]


class UnderstandResponse(BaseModel):
    """Structured intent response returned to the mobile app."""

    model_config = ConfigDict(extra="forbid")

    request_id: str
    command_id: str
    transcript: str
    language: str
    intent: StructuredIntent
    response_ml: str
    source: Literal["RULE_ENGINE", "SARVAM_105B", "FALLBACK"]


class SpeakResponse(BaseModel):
    """Text-to-speech response containing base64-encoded WAV audio."""

    model_config = ConfigDict(extra="forbid")

    request_id: str
    audio_format: Literal["wav", "mp3", "opus", "aac", "flac"]
    audio_base64: str
    language_code: str
    speaker: str
