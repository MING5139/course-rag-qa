import asyncio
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
