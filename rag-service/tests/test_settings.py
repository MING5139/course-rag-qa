import pytest
from fastapi.testclient import TestClient
from pydantic import ValidationError

from app.errors import EmbeddingConfigurationError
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


def test_unset_environment_rejects_the_documented_default_token(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.delenv("RAG_ENV", raising=False)
    monkeypatch.delenv("RAG_INTERNAL_SERVICE_TOKEN", raising=False)

    with pytest.raises(ValidationError, match="RAG_INTERNAL_SERVICE_TOKEN"):
        Settings(_env_file=None)


def test_unset_environment_rejects_a_blank_token(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("RAG_ENV", raising=False)
    monkeypatch.delenv("RAG_INTERNAL_SERVICE_TOKEN", raising=False)

    with pytest.raises(ValidationError, match="RAG_INTERNAL_SERVICE_TOKEN"):
        Settings(_env_file=None, rag_internal_service_token="   ")


def test_unset_environment_accepts_an_independent_token(monkeypatch: pytest.MonkeyPatch) -> None:
    monkeypatch.delenv("RAG_ENV", raising=False)
    monkeypatch.delenv("RAG_INTERNAL_SERVICE_TOKEN", raising=False)

    settings = Settings(_env_file=None, rag_internal_service_token="independent-token")

    assert settings.rag_env == ""
    assert settings.rag_internal_service_token == "independent-token"


@pytest.mark.parametrize("environment", ["local", "test", "LOCAL"])
def test_explicit_local_or_test_environment_allows_the_default_token(environment: str) -> None:
    settings = Settings(rag_env=environment)

    assert settings.rag_internal_service_token == DEFAULT_INTERNAL_SERVICE_TOKEN


def test_startup_fails_fast_for_a_misconfigured_openai_embedding_provider(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("RAG_EMBEDDING_PROVIDER", "openai")
    monkeypatch.setenv("EMBEDDING_API_BASE", "")
    monkeypatch.setenv("EMBEDDING_API_KEY", "")
    get_settings.cache_clear()

    with pytest.raises(EmbeddingConfigurationError):
        with TestClient(app):
            pass


def test_startup_fails_fast_for_an_unknown_embedding_provider(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setenv("RAG_EMBEDDING_PROVIDER", "unknown-provider")
    get_settings.cache_clear()

    with pytest.raises(EmbeddingConfigurationError):
        with TestClient(app):
            pass


def test_startup_succeeds_for_the_hashing_provider() -> None:
    with TestClient(app) as client:
        assert client.get("/internal/health").status_code == 200
