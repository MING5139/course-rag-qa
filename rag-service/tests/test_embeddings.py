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
    )
    provider = OpenAICompatibleEmbeddingProvider(settings, httpx.MockTransport(handler))

    with pytest.raises(EmbeddingUpstreamError) as error:
        provider.embed(["text"])

    assert error.value.status_code == 504
    assert error.value.code == "EMBEDDING_UPSTREAM_ERROR"
    assert calls == 3
