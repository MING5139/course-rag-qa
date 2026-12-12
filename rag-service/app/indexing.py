import uuid
from dataclasses import dataclass
from pathlib import Path
from typing import Protocol

from app.documents import StructuredChunker, extract_document
from app.embeddings import EmbeddingProvider, create_embedding_provider
from app.errors import (
    EmbeddingConfigurationError,
    EmbeddingUpstreamError,
    IndexResult,
    ModelConflictError,
)
from app.settings import Settings


@dataclass(frozen=True)
class IndexJob:
    course_id: uuid.UUID
    document_id: uuid.UUID
    storage_path: Path
    original_name: str
    content_hash: str
    embedding_model: str
    processing_version: int


class VectorStore(Protocol):
    def find_idempotent(
        self, job: IndexJob, model: str, dimension: int
    ) -> IndexResult | None: ...

    def replace(
        self,
        job: IndexJob,
        model: str,
        dimension: int,
        chunks,
        vectors: list[list[float]],
    ) -> IndexResult: ...

    def delete(self, document_id: uuid.UUID) -> int: ...

    def list_index_states(self, limit: int) -> list[dict]: ...


class IndexingService:
    def __init__(
        self,
        settings: Settings,
        store: VectorStore,
        provider: EmbeddingProvider | None = None,
    ) -> None:
        self.settings = settings
        self.store = store
        self.provider = provider or create_embedding_provider(settings)

    def index(self, job: IndexJob) -> IndexResult:
        model_mismatch = (
            job.embedding_model != self.provider.model
            or self.settings.embedding_model != self.provider.model
        )
        if model_mismatch:
            raise ModelConflictError("请求模型与 RAG 服务当前配置不一致，请同步配置后重试")
        replay = self.store.find_idempotent(job, self.provider.model, self.provider.dimension)
        if replay:
            return replay
        segments = extract_document(job.storage_path)
        chunks = StructuredChunker(self.settings).chunk(segments)
        vectors = self.provider.embed([chunk.content for chunk in chunks])
        if len(vectors) != len(chunks):
            # An upstream anomaly, not a model conflict: safe to retry.
            raise EmbeddingUpstreamError("Embedding 返回数量与知识分段数量不一致", 502)
        if any(len(vector) != self.provider.dimension for vector in vectors):
            raise EmbeddingConfigurationError("Embedding 向量维度与当前配置不一致")
        return self.store.replace(
            job,
            self.provider.model,
            self.provider.dimension,
            chunks,
            vectors,
        )
