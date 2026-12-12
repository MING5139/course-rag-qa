import time

import httpx

from app.errors import LlmConfigurationError, LlmUpstreamError
from app.settings import Settings


class OpenAICompatibleChatClient:
    def __init__(self, settings: Settings, transport: httpx.BaseTransport | None = None) -> None:
        self._settings = settings
        self._transport = transport
        self._endpoint = settings.llm_api_base.rstrip("/") + "/chat/completions"

    def complete(
        self,
        messages: list[dict[str, str]],
        *,
        temperature: float = 0.1,
        max_tokens: int = 1200,
        stage: str = "GENERATING",
    ) -> str:
        if not self._settings.llm_api_base or not self._settings.llm_api_key:
            raise LlmConfigurationError("大模型 API 地址和密钥必须同时配置")
        last_error = None
        for attempt in range(self._settings.llm_max_attempts):
            try:
                return self._request(messages, temperature, max_tokens)
            except LlmConfigurationError:
                raise
            except (httpx.TimeoutException, httpx.NetworkError) as exception:
                last_error = LlmUpstreamError("大模型服务连接或响应超时", 504, exception, stage)
            except httpx.HTTPStatusError as exception:
                if exception.response.status_code == 429:
                    # Already retried here with backoff; the caller must not retry again.
                    last_error = LlmUpstreamError(
                        "大模型服务触发限流，请稍后重试", 503, exception, stage, retryable=False
                    )
                elif exception.response.status_code >= 500:
                    last_error = LlmUpstreamError("大模型服务暂时不可用", 502, exception, stage)
                else:
                    raise LlmConfigurationError(
                        "大模型 API 拒绝了请求，请检查模型和接口配置"
                    ) from exception
            except (ValueError, KeyError, TypeError) as exception:
                last_error = LlmUpstreamError("大模型服务返回了无效响应", 502, exception, stage)
            if attempt + 1 < self._settings.llm_max_attempts:
                time.sleep(self._settings.llm_retry_backoff_seconds * (2 ** attempt))
        raise last_error or LlmUpstreamError("大模型服务调用失败", stage=stage)

    def _request(
        self,
        messages: list[dict[str, str]],
        temperature: float,
        max_tokens: int,
    ) -> str:
        with httpx.Client(transport=self._transport) as client:
            response = client.post(
                self._endpoint,
                headers={"Authorization": f"Bearer {self._settings.llm_api_key}"},
                json={
                    "model": self._settings.llm_model,
                    "messages": messages,
                    "stream": False,
                    "temperature": temperature,
                    "max_tokens": max_tokens,
                },
                timeout=self._settings.llm_timeout_seconds,
            )
            response.raise_for_status()
            payload = response.json()
        content = payload["choices"][0]["message"]["content"]
        if not isinstance(content, str) or not content.strip():
            raise ValueError("LLM response content is empty")
        return content.strip()
