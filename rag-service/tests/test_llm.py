import json

import httpx
import pytest

from app.errors import LlmConfigurationError
from app.llm import OpenAICompatibleChatClient
from app.settings import Settings


def settings() -> Settings:
    return Settings(
        llm_api_base="https://llm.example/v1",
        llm_api_key="test-llm-key",
        llm_model="glm-test",
        llm_retry_backoff_seconds=0,
    )


def test_chat_client_sends_non_streaming_model_request() -> None:
    requests = []

    def handler(request: httpx.Request) -> httpx.Response:
        requests.append(request)
        return httpx.Response(200, json={
            "model": "glm-test",
            "choices": [{"message": {"role": "assistant", "content": "答案 [1]"}}],
        })

    client = OpenAICompatibleChatClient(settings(), httpx.MockTransport(handler))

    assert client.complete([{"role": "user", "content": "question"}]) == "答案 [1]"
    body = json.loads(requests[0].content)
    assert body["model"] == "glm-test"
    assert body["stream"] is False
    assert body["messages"][0]["content"] == "question"
    assert requests[0].headers["Authorization"] == "Bearer test-llm-key"


def test_chat_client_retries_rate_limit_and_preserves_stage() -> None:
    calls = 0

    def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        if calls == 1:
            return httpx.Response(429, json={"error": "limited"})
        return httpx.Response(200, json={"choices": [{"message": {"content": "改写后问题"}}]})

    client = OpenAICompatibleChatClient(settings(), httpx.MockTransport(handler))

    assert client.complete([], stage="REWRITING") == "改写后问题"
    assert calls == 2


def test_chat_client_does_not_retry_permanent_client_error() -> None:
    calls = 0

    def handler(_request: httpx.Request) -> httpx.Response:
        nonlocal calls
        calls += 1
        return httpx.Response(400, json={"error": "invalid model"})

    client = OpenAICompatibleChatClient(settings(), httpx.MockTransport(handler))

    with pytest.raises(LlmConfigurationError):
        client.complete([])
    assert calls == 1


def test_exhausted_rate_limit_is_reported_as_not_retryable() -> None:
    from app.errors import LlmUpstreamError

    client = OpenAICompatibleChatClient(
        settings(),
        httpx.MockTransport(lambda _request: httpx.Response(429, json={"error": "limited"})),
    )

    with pytest.raises(LlmUpstreamError) as error:
        client.complete([{"role": "user", "content": "question"}], stage="REWRITING")

    assert error.value.status_code == 503
    assert error.value.stage == "REWRITING"
    assert error.value.retryable is False
