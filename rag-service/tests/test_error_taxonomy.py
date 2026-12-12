import pytest

from app.errors import (
    DocumentContentError,
    EmbeddingUpstreamError,
    IndexRequestInvalidError,
    LlmUpstreamError,
    ServiceError,
    StorageFileUnreadableError,
    StoragePathInvalidError,
)


def test_retryable_defaults_to_the_status_code() -> None:
    assert ServiceError(500, "X", "m", "S").retryable is True
    assert ServiceError(503, "X", "m", "S").retryable is True
    assert ServiceError(422, "X", "m", "S").retryable is False


def test_retryable_override_wins_over_the_status_code() -> None:
    assert ServiceError(503, "X", "m", "S", retryable=False).retryable is False
    assert ServiceError(422, "X", "m", "S", retryable=True).retryable is True


def test_upstream_errors_accept_a_retryable_override() -> None:
    rate_limited = EmbeddingUpstreamError("限流", 503, retryable=False)
    unavailable = EmbeddingUpstreamError("不可用", 502)
    llm_rate_limited = LlmUpstreamError("限流", 503, None, "REWRITING", retryable=False)
    llm_unavailable = LlmUpstreamError("不可用", 502)

    assert rate_limited.retryable is False
    assert unavailable.retryable is True
    assert llm_rate_limited.stage == "REWRITING"
    assert llm_rate_limited.retryable is False
    assert llm_unavailable.retryable is True


@pytest.mark.parametrize("error, code", [
    (DocumentContentError("解析失败"), "DOCUMENT_CONTENT_INVALID"),
    (StoragePathInvalidError("路径无效"), "STORAGE_PATH_INVALID"),
    (StorageFileUnreadableError("文件不可读"), "STORAGE_FILE_UNREADABLE"),
    (IndexRequestInvalidError("ID 不一致"), "INDEX_REQUEST_INVALID"),
])
def test_document_error_codes_are_distinct_and_not_retryable(error, code: str) -> None:
    assert error.code == code
    assert error.status_code == 422
    assert error.retryable is False
