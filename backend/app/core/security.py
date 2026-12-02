"""Security helpers: rate limiting, optional gateway token verification, and audio checks."""

from collections import deque
import io
import secrets
import threading
import time
import wave

from fastapi import Depends, Header, HTTPException, Request, status

from app.core.config import Settings, get_settings

ALLOWED_AUDIO_EXTENSIONS = {
    ".wav",
    ".mp3",
    ".aac",
    ".flac",
    ".ogg",
    ".opus",
    ".m4a",
    ".mp4",
    ".webm",
    ".amr",
}

ALLOWED_AUDIO_CONTENT_TYPES = {
    "audio/wav",
    "audio/x-wav",
    "audio/wave",
    "audio/vnd.wave",
    "audio/mpeg",
    "audio/mp3",
    "audio/aac",
    "audio/flac",
    "audio/ogg",
    "audio/opus",
    "audio/mp4",
    "audio/m4a",
    "audio/x-m4a",
    "audio/webm",
    "audio/amr",
    "application/octet-stream",
}


class SlidingWindowRateLimiter:
    """Thread-safe in-memory sliding window rate limiter keyed by client IP."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._hits: dict[str, deque[float]] = {}

    def check(self, client_key: str, max_requests: int, window_seconds: int) -> None:
        """Raise HTTP 429 if the client exceeds max_requests within window_seconds."""
        now = time.monotonic()
        cutoff = now - window_seconds
        with self._lock:
            bucket = self._hits.setdefault(client_key, deque())
            while bucket and bucket[0] <= cutoff:
                bucket.popleft()
            if len(bucket) >= max_requests:
                raise HTTPException(
                    status_code=status.HTTP_429_TOO_MANY_REQUESTS,
                    detail={
                        "code": "RATE_LIMIT_EXCEEDED",
                        "message_ml": "കുറച്ച് സമയം കഴിഞ്ഞ് വീണ്ടും ശ്രമിക്കൂ.",
                    },
                )
            bucket.append(now)

    def reset(self) -> None:
        """Clear rate-limit state (intended for tests)."""
        with self._lock:
            self._hits.clear()


rate_limiter = SlidingWindowRateLimiter()


def enforce_rate_limit(
    request: Request,
    settings: Settings = Depends(get_settings),
) -> None:
    """FastAPI dependency applying per-client rate limiting."""
    forwarded = request.headers.get("X-Forwarded-For", "").split(",")[0].strip()
    client_ip = forwarded or (request.client.host if request.client else "unknown")
    rate_limiter.check(
        client_key=client_ip,
        max_requests=settings.rate_limit_requests,
        window_seconds=settings.rate_limit_window_seconds,
    )


def verify_app_token(
    x_app_token: str | None = Header(default=None, alias="X-App-Token"),
    settings: Settings = Depends(get_settings),
) -> None:
    """Verify optional X-App-Token when BACKEND_API_TOKEN is configured."""
    expected = (
        settings.backend_api_token.get_secret_value().strip()
        if settings.backend_api_token is not None
        else ""
    )
    if not expected:
        return
    if not x_app_token or not secrets.compare_digest(x_app_token, expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail={
                "code": "UNAUTHORIZED",
                "message_ml": "അനുമതി ലഭിച്ചില്ല.",
            },
        )


def validate_audio_upload(
    audio_bytes: bytes,
    filename: str | None,
    content_type: str | None,
    settings: Settings,
) -> tuple[str, str]:
    """Validate audio upload size, format, and WAV duration without persisting to disk."""
    if not audio_bytes:
        raise HTTPException(
            status_code=status.HTTP_400_BAD_REQUEST,
            detail={
                "code": "EMPTY_AUDIO",
                "message_ml": "ശബ്ദം ഒന്നും കേട്ടില്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ.",
            },
        )

    if len(audio_bytes) > settings.max_audio_bytes:
        raise HTTPException(
            status_code=status.HTTP_413_CONTENT_TOO_LARGE,
            detail={
                "code": "AUDIO_TOO_LARGE",
                "message_ml": "റെക്കോർഡിംഗ് വളരെ വലുതാണ്. ദയവായി ചുരുക്കി സംസാരിക്കൂ.",
            },
        )

    safe_name = (filename or "recording.wav").strip() or "recording.wav"
    lower_name = safe_name.lower()
    ext = f".{lower_name.rsplit('.', 1)[-1]}" if "." in lower_name else ""
    normalized_ct = (content_type or "").split(";")[0].strip().lower()

    if ext and ext not in ALLOWED_AUDIO_EXTENSIONS:
        raise HTTPException(
            status_code=status.HTTP_415_UNSUPPORTED_MEDIA_TYPE,
            detail={
                "code": "UNSUPPORTED_AUDIO_FORMAT",
                "message_ml": "ഈ ഓഡിയോ ഫോർമാറ്റ് പിന്തുണയ്ക്കുന്നില്ല.",
            },
        )

    if normalized_ct and normalized_ct not in ALLOWED_AUDIO_CONTENT_TYPES:
        raise HTTPException(
            status_code=status.HTTP_415_UNSUPPORTED_MEDIA_TYPE,
            detail={
                "code": "UNSUPPORTED_CONTENT_TYPE",
                "message_ml": "ഈ ഓഡിയോ ഫോർമാറ്റ് പിന്തുണയ്ക്കുന്നില്ല.",
            },
        )

    if audio_bytes[:4] == b"RIFF" and audio_bytes[8:12] == b"WAVE":
        try:
            with wave.open(io.BytesIO(audio_bytes), "rb") as wav_file:
                frames = wav_file.getnframes()
                rate = wav_file.getframerate()
                if frames <= 0 or rate <= 0:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail={
                            "code": "EMPTY_AUDIO",
                            "message_ml": "ശബ്ദം ഒന്നും കേട്ടില്ല. ദയവായി വീണ്ടും സംസാരിക്കൂ.",
                        },
                    )
                duration = frames / float(rate)
                if duration > settings.max_audio_duration_seconds:
                    raise HTTPException(
                        status_code=status.HTTP_400_BAD_REQUEST,
                        detail={
                            "code": "AUDIO_TOO_LONG",
                            "message_ml": "ദയവായി 30 സെക്കൻഡിനുള്ളിൽ സംസാരിക്കൂ.",
                        },
                    )
        except wave.Error as exc:
            raise HTTPException(
                status_code=status.HTTP_400_BAD_REQUEST,
                detail={
                    "code": "INVALID_WAV_AUDIO",
                    "message_ml": "ശബ്ദം വ്യക്തമല്ല. ദയവായി വീണ്ടും ശ്രമിക്കൂ.",
                },
            ) from exc

    resolved_ct = normalized_ct or "audio/wav"
    return safe_name, resolved_ct
