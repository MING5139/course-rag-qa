import pytest

from app.settings import DEFAULT_INTERNAL_SERVICE_TOKEN, get_settings


@pytest.fixture(autouse=True)
def isolate_local_provider_configuration(monkeypatch: pytest.MonkeyPatch):
    """Keep developer .env credentials and provider choices out of the offline test suite."""
    monkeypatch.setenv("RAG_ENV", "test")
    monkeypatch.setenv("RAG_INTERNAL_SERVICE_TOKEN", DEFAULT_INTERNAL_SERVICE_TOKEN)
    monkeypatch.setenv("RAG_EMBEDDING_PROVIDER", "hashing")
    monkeypatch.setenv("EMBEDDING_MODEL", "hashing-local-v1")
    monkeypatch.setenv("EMBEDDING_DIMENSION", "64")
    monkeypatch.setenv("EMBEDDING_API_BASE", "https://provider.example/v1")
    monkeypatch.setenv("EMBEDDING_API_KEY", "test-key")
    monkeypatch.setenv("LLM_API_BASE", "https://llm.example/v1")
    monkeypatch.setenv("LLM_API_KEY", "test-llm-key")
    monkeypatch.setenv("LLM_MODEL", "glm-5.4")
    get_settings.cache_clear()
    yield
    get_settings.cache_clear()
