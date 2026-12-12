import json
import math

import httpx
import pytest

from app.embeddings import HashingEmbeddingProvider, OpenAICompatibleEmbeddingProvider
from app.errors import EmbeddingConfigurationError, EmbeddingUpstreamError
from app.settings import Settings


def test_hashing_provider_is_deterministic_normalized_and_dimension_safe() -> None:
    provider = HashingEmbeddingProvider("test-hashing-v1", 32)

    first = provider.embed(["进程是资源分配的基本单位"])[0]
    second = provider.embed(["进程是资源分配的基本单位"])[0]
    other = provider.embed(["文件系统负责持久化存储"])[0]

    assert len(first) == 32
    assert first == second
    assert first != other
    assert math.isclose(math.sqrt(sum(value * value for value in first)), 1.0)


def test_openai_compatible_provider_sends_model_and_validates_dimensions() -> None:
    requests = []

    def handler(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(200, json={
            "data": [
                {"index": 1, "embedding": [0.2, 0.3, 0.4]},
                {"index": 0, "embedding": [0.1, 0.2, 0.3]},
            ]
        })

    settings = Settings(
        rag_embedding_provider="openai",
        embedding_api_base="https://provider.example/v1",
        embedding_api_key="test-key",
        embedding_model="embedding-test",
        embedding_dimension=3,
        embedding_max_attempts=1,
    )
    provider = OpenAICompatibleEmbeddingProvider(settings, httpx.MockTransport(handler))

    vectors = provider.embed(["first", "second"])

    assert vectors == [[0.1, 0.2, 0.3], [0.2, 0.3, 0.4]]
    body = json.loads(requests[0].content)
    assert body["model"] == "embedding-test"
    assert body["dimensions"] == 3
    assert requests[0].url == "https://provider.example/v1/embeddings"
    assert requests[0].headers["Authorization"] == "Bearer test-key"


def test_openai_compatible_provider_rejects_dimension_mismatch() -> None:
    settings = Settings(
        embedding_api_base="https://provider.example/v1",
        embedding_api_key="test-key",
        embedding_model="embedding-test",
        embedding_dimension=4,
        embedding_max_attempts=1,
    )
    transport = httpx.MockTransport(lambda _request: httpx.Response(200, json={
        "data": [{"index": 0, "embedding": [0.1, 0.2, 0.3]}]
    }))

    with pytest.raises(EmbeddingConfigurationError, match="维度") as error:
        OpenAICompatibleEmbeddingProvider(settings, transport).embed(["text"])

    assert error.value.code == "EMBEDDING_CONFIGURATION_ERROR"


def test_openai_compatible_provider_retries_timeout_with_finite_limit() -> None:
    calls = 0

    def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        raise httpx.ReadTimeout("test timeout")

    settings = Settings(
        embedding_api_base="https://provider.example/v1",
        embedding_api_key="test-key",
        embedding_model="embedding-test",
        embedding_dimension=3,
        embedding_max_attempts=3,
        embedding_retry_backoff_seconds=0,
    )
    provider = OpenAICompatibleEmbeddingProvider(settings, httpx.MockTransport(handler))

    with pytest.raises(EmbeddingUpstreamError) as error:
        provider.embed(["text"])

    assert error.value.status_code == 504
    assert error.value.code == "EMBEDDING_UPSTREAM_ERROR"
    assert calls == 3


def test_openai_compatible_provider_batches_requests_and_preserves_order() -> None:
    batch_sizes = []

    def handler(request: httpx.Request) -> httpx.Response:
        body = json.loads(request.content)
        batch_sizes.append(len(body["input"]))
        return httpx.Response(200, json={"data": [
            {"index": index, "embedding": [float(text), 0.0]}
            for index, text in enumerate(body["input"])
        ]})

    settings = Settings(
        embedding_api_base="https://provider.example/v1",
        embedding_api_key="test-key",
        embedding_dimension=2,
        embedding_batch_size=2,
        embedding_retry_backoff_seconds=0,
    )

    vectors = OpenAICompatibleEmbeddingProvider(settings, httpx.MockTransport(handler)).embed(
        ["0", "1", "2", "3", "4"]
    )

    assert batch_sizes == [2, 2, 1]
    assert vectors == [[float(index), 0.0] for index in range(5)]


def test_openai_compatible_provider_retries_rate_limit_with_exponential_backoff(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    calls = 0
    sleeps = []
    monkeypatch.setattr("app.embeddings.time.sleep", sleeps.append)

    def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        if calls < 3:
            return httpx.Response(429, json={"error": "rate limited"})
        return httpx.Response(200, json={"data": [{"index": 0, "embedding": [0.1, 0.2]}]})

    settings = Settings(
        embedding_api_base="https://provider.example/v1",
        embedding_api_key="test-key",
        embedding_dimension=2,
        embedding_max_attempts=3,
        embedding_retry_backoff_seconds=0.5,
    )

    provider = OpenAICompatibleEmbeddingProvider(settings, httpx.MockTransport(handler))
    vectors = provider.embed(["text"])

    assert vectors == [[0.1, 0.2]]
    assert calls == 3
    assert sleeps == [0.5, 1.0]


def test_exhausted_rate_limit_is_reported_as_not_retryable(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr("app.embeddings.time.sleep", lambda _seconds: None)
    settings = Settings(
        rag_embedding_provider="openai",
        embedding_api_base="https://provider.example/v1",
        embedding_api_key="test-key",
        embedding_dimension=2,
        embedding_max_attempts=2,
        embedding_retry_backoff_seconds=0,
    )
    transport = httpx.MockTransport(lambda _request: httpx.Response(429, json={"error": "limited"}))

    with pytest.raises(EmbeddingUpstreamError) as error:
        OpenAICompatibleEmbeddingProvider(settings, transport).embed(["text"])

    assert error.value.status_code == 503
    assert error.value.code == "EMBEDDING_UPSTREAM_ERROR"
    assert error.value.retryable is False
