from dataclasses import dataclass
from typing import Any


class ServiceError(Exception):
    def __init__(
        self,
        status_code: int,
        code: str,
        message: str,
        stage: str,
        cause: Exception | None = None,
        retryable: bool | None = None,
    ) -> None:
        super().__init__(message)
        self.status_code = status_code
        self.code = code
        self.message = message
        self.stage = stage
        self.cause = cause
        self._retryable = retryable

    @property
    def retryable(self) -> bool:
        if self._retryable is not None:
            return self._retryable
        return self.status_code >= 500

    def as_dict(self) -> dict[str, Any]:
        return {"code": self.code, "message": self.message, "stage": self.stage}


class DocumentContentError(ServiceError):
    def __init__(self, message: str, cause: Exception | None = None) -> None:
        super().__init__(422, "DOCUMENT_CONTENT_INVALID", message, "PARSING", cause)


class StoragePathInvalidError(ServiceError):
    def __init__(self, message: str, cause: Exception | None = None) -> None:
        super().__init__(422, "STORAGE_PATH_INVALID", message, "VALIDATING", cause)


class StorageFileUnreadableError(ServiceError):
    def __init__(
        self,
        message: str,
        cause: Exception | None = None,
        stage: str = "VALIDATING",
    ) -> None:
        super().__init__(422, "STORAGE_FILE_UNREADABLE", message, stage, cause)


class IndexRequestInvalidError(ServiceError):
    def __init__(self, message: str, cause: Exception | None = None) -> None:
        super().__init__(422, "INDEX_REQUEST_INVALID", message, "VALIDATING", cause)


class LegacyConverterUnavailableError(ServiceError):
    def __init__(self, message: str, cause: Exception | None = None) -> None:
        super().__init__(422, "LEGACY_CONVERTER_UNAVAILABLE", message, "PARSING", cause)


class LegacyConversionFailedError(ServiceError):
    def __init__(self, message: str, cause: Exception | None = None) -> None:
        super().__init__(422, "LEGACY_CONVERSION_FAILED", message, "PARSING", cause)


class ModelConflictError(ServiceError):
    def __init__(self, message: str) -> None:
        super().__init__(422, "EMBEDDING_MODEL_CONFLICT", message, "INDEXING")


class EmbeddingConfigurationError(ServiceError):
    def __init__(self, message: str) -> None:
        super().__init__(422, "EMBEDDING_CONFIGURATION_ERROR", message, "EMBEDDING")


class EmbeddingUpstreamError(ServiceError):
    def __init__(
        self,
        message: str,
        status_code: int = 502,
        cause: Exception | None = None,
        retryable: bool | None = None,
    ) -> None:
        super().__init__(
            status_code, "EMBEDDING_UPSTREAM_ERROR", message, "EMBEDDING", cause, retryable
        )


class LlmConfigurationError(ServiceError):
    def __init__(self, message: str) -> None:
        super().__init__(422, "LLM_CONFIGURATION_ERROR", message, "GENERATING")


class LlmUpstreamError(ServiceError):
    def __init__(
        self,
        message: str,
        status_code: int = 502,
        cause: Exception | None = None,
        stage: str = "GENERATING",
        retryable: bool | None = None,
    ) -> None:
        super().__init__(status_code, "LLM_UPSTREAM_ERROR", message, stage, cause, retryable)


@dataclass(frozen=True)
class IndexResult:
    chunk_count: int
    embedding_model: str
    vector_dimension: int
    idempotent_replay: bool = False
