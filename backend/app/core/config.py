"""Application settings loaded from environment variables."""

from functools import lru_cache
from typing import Literal

from pydantic import SecretStr
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    """Runtime configuration for the Malayalam Voice Assistant backend."""

    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    app_name: str = "AssistMe Malayalam Voice Gateway"
    app_version: str = "1.0.0"

    sarvam_api_key: SecretStr | None = None
    sarvam_base_url: str = "https://api.sarvam.ai"
    sarvam_stt_model: str = "saaras:v4"
    sarvam_stt_mode: Literal[
        "transcribe", "codemix", "verbatim", "translit", "translate"
    ] = "codemix"
    sarvam_llm_model: str = "sarvam-105b"
    sarvam_tts_model: str = "bulbul:v3"
    sarvam_tts_speaker: str = "shubh"
    sarvam_timeout_seconds: float = 20.0

    backend_api_token: SecretStr | None = None
    max_audio_bytes: int = 5 * 1024 * 1024
    max_audio_duration_seconds: float = 30.0
    max_transcript_chars: int = 500
    max_tts_chars: int = 500

    rate_limit_requests: int = 60
    rate_limit_window_seconds: int = 60

    log_level: str = "INFO"

    def get_sarvam_api_key(self) -> str | None:
        """Return the raw Sarvam API key only for outbound API headers."""
        if self.sarvam_api_key is None:
            return None
        value = self.sarvam_api_key.get_secret_value().strip()
        if not value or value == "your_sarvam_api_key_here":
            return None
        return value


@lru_cache(maxsize=1)
def get_settings() -> Settings:
    """Return cached settings instance."""
    return Settings()
