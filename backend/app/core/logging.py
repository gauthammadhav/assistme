"""Minimal privacy-safe logging helpers (never log API keys, audio, or raw transcripts)."""

import logging
from typing import Any


def configure_logging(level: str = "INFO") -> logging.Logger:
    """Configure root logger for the voice gateway."""
    numeric_level = getattr(logging, level.upper(), logging.INFO)
    logging.basicConfig(
        level=numeric_level,
        format="%(asctime)s | %(levelname)s | %(name)s | %(message)s",
    )
    return logging.getLogger("assistme.voice")


def log_voice_event(
    logger: logging.Logger,
    event: str,
    request_id: str,
    **fields: Any,
) -> None:
    """Emit structured metadata without user audio or transcript content."""
    safe_parts = [f"event={event}", f"request_id={request_id}"]
    for key, value in fields.items():
        if key in {"transcript", "text", "audio", "audio_base64", "api_key"}:
            continue
        safe_parts.append(f"{key}={value}")
    logger.info(" | ".join(safe_parts))
