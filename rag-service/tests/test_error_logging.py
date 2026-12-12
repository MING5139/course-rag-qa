import asyncio
import json
import logging

from app.errors import ServiceError
from app.main import service_error_handler


def test_server_error_logs_safe_operation_context_and_cause(caplog) -> None:
    cause = RuntimeError("database connection detail")
    error = ServiceError(503, "VECTOR_STORE_ERROR", "向量索引暂时不可用", "INDEXING", cause)

    with caplog.at_level(logging.ERROR, logger="app.main"):
        response = asyncio.run(service_error_handler(None, error))

    assert response.status_code == 503
    assert "VECTOR_STORE_ERROR" in caplog.text
    assert "stage=INDEXING" in caplog.text
    assert "database connection detail" in caplog.text
    assert "Embedding API" not in caplog.text


def test_client_error_logs_a_warning_with_code_stage_and_safe_message(caplog) -> None:
    error = ServiceError(422, "DOCUMENT_CONTENT_INVALID", "文档没有可提取的有效文字", "PARSING")

    with caplog.at_level(logging.WARNING, logger="app.main"):
        response = asyncio.run(service_error_handler(None, error))

    assert response.status_code == 422
    assert json.loads(response.body)["retryable"] is False
    assert "DOCUMENT_CONTENT_INVALID" in caplog.text
    assert "stage=PARSING" in caplog.text
    assert "文档没有可提取的有效文字" in caplog.text
    assert all(record.levelno == logging.WARNING for record in caplog.records)


def test_client_error_log_contains_only_code_stage_and_safe_message(caplog) -> None:
    error = ServiceError(422, "STORAGE_PATH_INVALID", "资料文件路径超出允许范围", "VALIDATING")

    with caplog.at_level(logging.WARNING, logger="app.main"):
        asyncio.run(service_error_handler(None, error))

    assert caplog.records[-1].getMessage() == (
        "RAG request rejected: code=STORAGE_PATH_INVALID stage=VALIDATING "
        "message=资料文件路径超出允许范围"
    )
