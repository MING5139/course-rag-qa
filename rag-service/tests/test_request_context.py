import logging

from fastapi.testclient import TestClient

from app.logging_context import RequestIdFilter, request_id_var, resolve_request_id
from app.main import app


def test_health_response_carries_a_generated_request_id() -> None:
    with TestClient(app) as client:
        response = client.get("/internal/health")

    assert response.status_code == 200
    assert response.headers["X-Request-Id"]


def test_well_formed_request_id_is_reused_and_unsafe_one_is_replaced() -> None:
    with TestClient(app) as client:
        kept = client.get("/internal/health", headers={"X-Request-Id": "trace-2026-12-11"})
        replaced = client.get("/internal/health", headers={"X-Request-Id": "x" * 65})

    assert kept.headers["X-Request-Id"] == "trace-2026-12-11"
    assert replaced.headers["X-Request-Id"] != "x" * 65
    assert len(replaced.headers["X-Request-Id"]) <= 64


def test_resolve_request_id_rejects_malformed_candidates() -> None:
    assert resolve_request_id("trace_1") == "trace_1"
    assert resolve_request_id(None) != "-"
    assert resolve_request_id("bad value") != "bad value"


def test_logging_filter_exposes_the_current_request_id(caplog) -> None:
    token = request_id_var.set("trace-abc")
    try:
        with caplog.at_level(logging.INFO, logger="app.request_context_test"):
            logging.getLogger("app.request_context_test").addFilter(RequestIdFilter())
            logging.getLogger("app.request_context_test").info("structured message")
    finally:
        request_id_var.reset(token)

    assert caplog.records[-1].request_id == "trace-abc"
