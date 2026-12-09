import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.main import app
from app.settings import DEFAULT_INTERNAL_SERVICE_TOKEN, Settings, get_settings


def test_non_local_environment_rejects_default_internal_token() -> None:
    with pytest.raises(ValidationError, match="RAG_INTERNAL_SERVICE_TOKEN"):
        Settings(rag_env="production")


def test_non_local_environment_requires_an_independent_token() -> None:
    settings = Settings(
        rag_env="production",
        rag_internal_service_token="independent-test-token",
    )

    assert settings.rag_internal_service_token == "independent-test-token"


def test_non_local_application_startup_rejects_default_token(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("RAG_ENV", "production")
    monkeypatch.setenv("RAG_INTERNAL_SERVICE_TOKEN", DEFAULT_INTERNAL_SERVICE_TOKEN)
    get_settings.cache_clear()

    with pytest.raises(ValidationError, match="RAG_INTERNAL_SERVICE_TOKEN"):
        with TestClient(app):
            pass
