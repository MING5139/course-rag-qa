import hashlib
import math
import re
import time
from typing import Protocol

import httpx

from app.errors import EmbeddingConfigurationError, EmbeddingUpstreamError
from app.settings import Settings


class EmbeddingProvider(Protocol):
    @property
    def model(self) -> str: ...

    @property
    def dimension(self) -> int: ...

    def embed(self, texts: list[str]) -> list[list[float]]: ...


class HashingEmbeddingProvider:
    """Deterministic local/test vectors; not a semantic model and not for quality evaluation."""

    def __init__(self, model: str, dimension: int) -> None:
        self._model = model
        self._dimension = dimension

    @property
    def model(self) -> str:
        return self._model

    @property
    def dimension(self) -> int:
        return self._dimension

    def embed(self, texts: list[str]) -> list[list[float]]:
        return [self._embed(text) for text in texts]

    def _embed(self, text: str) -> list[float]:
        tokens = re.findall(r"[\u4e00-\u9fff]|[a-z0-9]+", text.lower())
        features = tokens + [
            f"{left}:{right}" for left, right in zip(tokens, tokens[1:], strict=False)
        ]
        vector = [0.0] * self._dimension
        for feature in features or [f"length:{len(text)}"]:
            digest = hashlib.blake2b(feature.encode("utf-8"), digest_size=8).digest()
            value = int.from_bytes(digest, "big")
            index = value % self._dimension
            vector[index] += 1.0 if digest[0] & 1 else -1.0
        norm = math.sqrt(sum(value * value for value in vector)) or 1.0
        return [value / norm for value in vector]


class OpenAICompatibleEmbeddingProvider:
    def __init__(
        self,
        settings: Settings,
        transport: httpx.BaseTransport | None = None,
    ) -> None:
        if not settings.embedding_api_base or not settings.embedding_api_key:
            raise EmbeddingConfigurationError("Embedding API 地址和密钥必须同时配置")
        self._settings = settings
        self._transport = transport
        self._endpoint = settings.embedding_api_base.rstrip("/") + "/embeddings"

    @property
    def model(self) -> str:
        return self._settings.embedding_model

    @property
    def dimension(self) -> int:
        return self._settings.embedding_dimension

    def embed(self, texts: list[str]) -> list[list[float]]:
        if not texts:
            return []
        vectors: list[list[float]] = []
        for start in range(0, len(texts), self._settings.embedding_batch_size):
            batch = texts[start:start + self._settings.embedding_batch_size]
            vectors.extend(self._embed_batch(batch))
        return vectors

    def _embed_batch(self, texts: list[str]) -> list[list[float]]:
        last_error = None
        for attempt in range(self._settings.embedding_max_attempts):
            try:
                return self._request(texts)
            except EmbeddingConfigurationError:
                raise
            except (httpx.TimeoutException, httpx.NetworkError) as exception:
                last_error = EmbeddingUpstreamError("Embedding 服务连接或响应超时", 504, exception)
            except httpx.HTTPStatusError as exception:
                if exception.response.status_code == 429:
                    # Already retried here with backoff; the caller must not retry again.
                    last_error = EmbeddingUpstreamError(
                        "Embedding 服务触发限流，请稍后重试", 503, exception, retryable=False
                    )
                elif exception.response.status_code >= 500:
                    last_error = EmbeddingUpstreamError("Embedding 服务暂时不可用", 502, exception)
                else:
                    raise EmbeddingConfigurationError(
                        "Embedding API 拒绝了请求，请检查模型和接口配置"
                    ) from exception
            except (ValueError, KeyError, TypeError) as exception:
                last_error = EmbeddingUpstreamError("Embedding 服务返回了无效响应", 502, exception)
            if attempt + 1 < self._settings.embedding_max_attempts:
                time.sleep(self._settings.embedding_retry_backoff_seconds * (2 ** attempt))
        raise last_error or EmbeddingUpstreamError("Embedding 服务调用失败")

    def _request(self, texts: list[str]) -> list[list[float]]:
        with httpx.Client(transport=self._transport) as client:
            response = client.post(
                self._endpoint,
                headers={"Authorization": f"Bearer {self._settings.embedding_api_key}"},
                json={
                    "model": self.model,
                    "input": texts,
                    "dimensions": self.dimension,
                },
                timeout=self._settings.embedding_timeout_seconds,
            )
            response.raise_for_status()
            payload = response.json()
        data = sorted(payload["data"], key=lambda item: item["index"])
        if len(data) != len(texts):
            raise ValueError("Embedding response count mismatch")
        vectors = [[float(value) for value in item["embedding"]] for item in data]
        if any(
            len(vector) != self.dimension
            or not all(math.isfinite(value) for value in vector)
            for vector in vectors
        ):
            raise EmbeddingConfigurationError("Embedding API 返回维度与当前配置不一致")
        return vectors


def create_embedding_provider(settings: Settings) -> EmbeddingProvider:
    provider = settings.rag_embedding_provider.lower()
    if provider == "hashing":
        return HashingEmbeddingProvider(settings.embedding_model, settings.embedding_dimension)
    if provider == "openai":
        return OpenAICompatibleEmbeddingProvider(settings)
    raise EmbeddingConfigurationError("RAG_EMBEDDING_PROVIDER 仅支持 hashing 或 openai")
