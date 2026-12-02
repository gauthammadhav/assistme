"""Request schemas for voice endpoints."""

from pydantic import BaseModel, ConfigDict, Field, field_validator


class UnderstandRequest(BaseModel):
    """Transcript understanding request."""

    model_config = ConfigDict(extra="forbid")

    request_id: str | None = Field(default=None, max_length=64)
    transcript: str = Field(..., min_length=1, max_length=500)
    language: str = Field(default="ml-IN", min_length=2, max_length=16)

    @field_validator("transcript")
    @classmethod
    def strip_transcript(cls, value: str) -> str:
        cleaned = value.strip()
        if not cleaned:
            raise ValueError("Transcript must not be blank.")
        return cleaned


class SpeakRequest(BaseModel):
    """Malayalam text-to-speech request."""

    model_config = ConfigDict(extra="forbid")

    request_id: str | None = Field(default=None, max_length=64)
    text: str = Field(..., min_length=1, max_length=500)
    language_code: str = Field(default="ml-IN", min_length=2, max_length=16)
    speaker: str | None = Field(default=None, max_length=32)
    pace: float = Field(default=0.95, ge=0.5, le=2.0)

    @field_validator("text")
    @classmethod
    def strip_text(cls, value: str) -> str:
        cleaned = value.strip()
        if not cleaned:
            raise ValueError("Text must not be blank.")
        return cleaned
