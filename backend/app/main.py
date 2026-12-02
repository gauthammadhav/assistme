"""FastAPI application entrypoint for the AssistMe Malayalam Voice Gateway."""

from contextlib import asynccontextmanager

from fastapi import FastAPI
import httpx

from app.api.voice_routes import router as voice_router
from app.core.config import get_settings
from app.core.logging import configure_logging


@asynccontextmanager
async def lifespan(app: FastAPI):
    """Manage shared async HTTP client across application lifecycle."""
    settings = get_settings()
    configure_logging(settings.log_level)
    app.state.http_client = httpx.AsyncClient(timeout=settings.sarvam_timeout_seconds)
    try:
        yield
    finally:
        await app.state.http_client.aclose()


def create_app() -> FastAPI:
    """Create and configure the FastAPI application instance."""
    settings = get_settings()
    app = FastAPI(
        title=settings.app_name,
        version=settings.app_version,
        docs_url="/docs",
        redoc_url=None,
        lifespan=lifespan,
    )
    app.include_router(voice_router)
    return app


app = create_app()
