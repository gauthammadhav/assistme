"""Domain exceptions for upstream Sarvam AI gateway operations."""


class SarvamGatewayError(Exception):
    """Structured error mapped to HTTP responses with Malayalam user fallbacks."""

    def __init__(
        self,
        status_code: int,
        code: str,
        message_ml: str,
        detail: str = "",
    ) -> None:
        super().__init__(detail or code)
        self.status_code = status_code
        self.code = code
        self.message_ml = message_ml
        self.detail = detail
