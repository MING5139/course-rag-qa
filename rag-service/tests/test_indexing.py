import uuid
from pathlib import Path

import pytest

from app.documents import ExtractedSegment, SourceLocation
from app.errors import EmbeddingUpstreamError, IndexResult
from app.indexing import IndexingService, IndexJob
from app.settings import Settings


class StubStore:
    def __init__(self) -> None:
        self.replaced = 0

    def find_idempotent(self, job: IndexJob, model: str, dimension: int) -> IndexResult | None:
        return None

    def replace(self, job, model, dimension, chunks, vectors) -> IndexResult:
        self.replaced += 1
        return IndexResult(len(chunks), model, dimension)


class MismatchedProvider:
    model = "test-model"
    dimension = 3

    def __init__(self, vectors: list[list[float]]) -> None:
        self.vectors = vectors

    def embed(self, texts: list[str]) -> list[list[float]]:
        return self.vectors


def build_job() -> IndexJob:
    return IndexJob(
        course_id=uuid.uuid4(),
        document_id=uuid.uuid4(),
        storage_path=Path("unused.pdf"),
        original_name="chapter.pdf",
        content_hash="a" * 64,
        embedding_model="test-model",
        processing_version=0,
    )


def test_vector_count_mismatch_is_a_retryable_upstream_error(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    monkeypatch.setattr(
        "app.indexing.extract_document",
        lambda _path: [
            ExtractedSegment("进程是资源分配的基本单位，内容足够长。" * 3,
                             SourceLocation("PDF_PAGE", page_number=1), 1)
        ],
    )
    settings = Settings(embedding_model="test-model", embedding_dimension=3)
    store = StubStore()
    service = IndexingService(settings, store, MismatchedProvider([]))

    with pytest.raises(EmbeddingUpstreamError) as error:
        service.index(build_job())

    assert error.value.status_code == 502
    assert error.value.code == "EMBEDDING_UPSTREAM_ERROR"
    assert error.value.retryable is True
    assert store.replaced == 0
