import uuid
from pathlib import Path

import fitz
import pytest
from fastapi.testclient import TestClient

from app.embeddings import HashingEmbeddingProvider
from app.errors import IndexResult, ModelConflictError
from app.indexing import IndexingService, IndexJob
from app.main import app, get_indexing_service
from app.settings import Settings, get_settings

TOKEN_HEADER = {"X-Internal-Service-Token": "local-rag-internal-token-change-me"}


class InMemoryVectorStore:
    def __init__(self) -> None:
        self.state: dict[uuid.UUID, tuple[int, str, str, int]] = {}
        self.chunks: dict[uuid.UUID, list] = {}
        self.course_ids: dict[uuid.UUID, uuid.UUID] = {}
        self.replaced_jobs: list[IndexJob] = []

    def find_idempotent(self, job: IndexJob, model: str, dimension: int) -> IndexResult | None:
        state = self.state.get(job.document_id)
        if state == (job.processing_version, job.content_hash, model, dimension):
            return IndexResult(len(self.chunks[job.document_id]), model, dimension, True)
        return None

    def replace(self, job, model, dimension, chunks, vectors) -> IndexResult:
        for other_id, chunks_for_document in self.chunks.items():
            if other_id != job.document_id and chunks_for_document:
                stored_model = self.state[other_id][2]
                stored_dimension = self.state[other_id][3]
                if (stored_model, stored_dimension) != (model, dimension):
                    raise ModelConflictError("课程索引模型或维度不一致")
        self.chunks[job.document_id] = list(chunks)
        self.state[job.document_id] = (job.processing_version, job.content_hash, model, dimension)
        self.course_ids[job.document_id] = job.course_id
        self.replaced_jobs.append(job)
        return IndexResult(len(chunks), model, dimension)

    def delete(self, document_id: uuid.UUID) -> int:
        self.state.pop(document_id, None)
        self.course_ids.pop(document_id, None)
        return len(self.chunks.pop(document_id, []))

    def list_index_states(self, limit: int) -> list[dict]:
        states = []
        for document_id, state in list(self.state.items())[:limit]:
            chunk_count = len(self.chunks[document_id])
            states.append(
                {
                    "documentId": str(document_id),
                    "courseId": str(self.course_ids[document_id]),
                    "processingVersion": state[0],
                    "embeddingModel": state[2],
                    "vectorDimension": state[3],
                    "chunkCount": chunk_count,
                    "storedChunkCount": chunk_count,
                }
            )
        return states


@pytest.fixture
def service_context():
    store = InMemoryVectorStore()
    settings = Settings(
        embedding_model="hashing-local-v1",
        embedding_dimension=64,
        chunk_target_chars=600,
        chunk_overlap_chars=100,
    )
    service = IndexingService(
        settings,
        store,
        HashingEmbeddingProvider(settings.embedding_model, settings.embedding_dimension),
    )
    app.dependency_overrides[get_indexing_service] = lambda: service
    with TestClient(app) as client:
        yield client, store
    app.dependency_overrides.clear()


def index_payload(document_id: uuid.UUID, storage_path: Path, version: int = 0) -> dict:
    return {
        "courseId": str(uuid.uuid4()),
        "documentId": str(document_id),
        "storagePath": str(storage_path),
        "originalName": "chapter.pdf",
        "contentHash": "a" * 64,
        "embeddingModel": "hashing-local-v1",
        "processingVersion": version,
    }


def write_pdf(
    path: Path,
    text: str = "Processes are fundamental units of resource allocation in an operating system.",
) -> None:
    document = fitz.open()
    page = document.new_page()
    page.insert_text((72, 72), text)
    document.save(path)
    document.close()


def test_index_contract_requires_internal_token(tmp_path: Path, service_context) -> None:
    client, _store = service_context
    document_id = uuid.uuid4()
    document = tmp_path / "chapter.pdf"
    write_pdf(document)

    response = client.post(
        f"/internal/documents/{document_id}/index",
        json=index_payload(document_id, document),
    )

    assert response.status_code == 401


def test_index_contract_persists_parsed_chunks_and_replays(service_context, tmp_path: Path) -> None:
    client, store = service_context
    document_id = uuid.uuid4()
    document = tmp_path / "chapter.pdf"
    write_pdf(document)
    payload = index_payload(document_id, document)

    response = client.post(
        f"/internal/documents/{document_id}/index", headers=TOKEN_HEADER, json=payload
    )
    replay = client.post(
        f"/internal/documents/{document_id}/index", headers=TOKEN_HEADER, json=payload
    )

    assert response.status_code == 200
    assert response.json()["chunkCount"] > 0
    assert response.json()["embeddingModel"] == "hashing-local-v1"
    assert response.json()["vectorDimension"] == 64
    assert replay.json() == response.json()
    assert len(store.replaced_jobs) == 1
    assert store.chunks[document_id][0].location.page_number == 1


def test_new_processing_version_replaces_instead_of_replaying(
    service_context,
    tmp_path: Path,
) -> None:
    client, store = service_context
    document_id = uuid.uuid4()
    document = tmp_path / "chapter.pdf"
    write_pdf(document)

    first = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, document),
    )
    second = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, document, version=1),
    )

    assert first.status_code == second.status_code == 200
    assert len(store.replaced_jobs) == 2
    assert store.state[document_id][0] == 1


def test_index_contract_rejects_missing_or_blank_document(service_context, tmp_path: Path) -> None:
    client, _store = service_context
    document_id = uuid.uuid4()
    missing = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, tmp_path / "missing.pdf"),
    )
    blank_path = tmp_path / "blank.pdf"
    write_pdf(blank_path, "")
    blank = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, blank_path),
    )

    assert missing.status_code == 422
    assert missing.json()["code"] == "STORAGE_FILE_UNREADABLE"
    assert blank.status_code == 422
    assert blank.json()["code"] == "DOCUMENT_CONTENT_INVALID"
    assert blank.json()["stage"] == "PARSING"


def test_index_contract_rejects_paths_outside_the_allowed_root(
    service_context,
    tmp_path: Path,
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    client, _store = service_context
    document_id = uuid.uuid4()
    outside = tmp_path / "outside.pdf"
    write_pdf(outside)

    relative = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, Path("chapter.pdf")),
    )
    assert relative.status_code == 422
    assert relative.json()["code"] == "STORAGE_PATH_INVALID"

    allowed_root = tmp_path / "allowed"
    allowed_root.mkdir()
    monkeypatch.setenv("RAG_STORAGE_ROOT", str(allowed_root))
    get_settings.cache_clear()

    rejected = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, outside),
    )
    inside = allowed_root / "chapter.pdf"
    write_pdf(inside)
    accepted = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, inside),
    )

    assert rejected.status_code == 422
    assert rejected.json()["code"] == "STORAGE_PATH_INVALID"
    assert accepted.status_code == 200


def test_path_document_id_mismatch_is_rejected_with_a_dedicated_code(
    service_context,
    tmp_path: Path,
) -> None:
    client, _store = service_context
    document_id = uuid.uuid4()
    document = tmp_path / "chapter.pdf"
    write_pdf(document)
    payload = index_payload(uuid.uuid4(), document)

    response = client.post(
        f"/internal/documents/{document_id}/index", headers=TOKEN_HEADER, json=payload
    )

    assert response.status_code == 422
    assert response.json()["code"] == "INDEX_REQUEST_INVALID"


def test_model_mismatch_returns_safe_structured_error(service_context, tmp_path: Path) -> None:
    client, _store = service_context
    document_id = uuid.uuid4()
    document = tmp_path / "chapter.pdf"
    write_pdf(document)
    payload = index_payload(document_id, document)
    payload["embeddingModel"] = "another-model"

    response = client.post(
        f"/internal/documents/{document_id}/index", headers=TOKEN_HEADER, json=payload
    )

    assert response.status_code == 422
    assert response.json()["code"] == "EMBEDDING_MODEL_CONFLICT"
    assert "another-model" not in response.text


def test_delete_contract_is_idempotent_and_requires_token(service_context) -> None:
    client, _store = service_context
    path = f"/internal/documents/{uuid.uuid4()}/index"

    assert client.delete(path).status_code == 401
    assert client.delete(path, headers=TOKEN_HEADER).status_code == 204
    assert client.delete(path, headers=TOKEN_HEADER).status_code == 204


def test_index_state_lists_indexed_documents_and_requires_token(service_context, tmp_path) -> None:
    client, _store = service_context
    document_id = uuid.uuid4()
    document = tmp_path / "chapter.pdf"
    write_pdf(document)
    payload = index_payload(document_id, document)

    assert client.get("/internal/documents/index-state").status_code == 401

    indexed = client.post(
        f"/internal/documents/{document_id}/index", headers=TOKEN_HEADER, json=payload
    )
    states = client.get("/internal/documents/index-state", headers=TOKEN_HEADER)

    assert states.status_code == 200
    assert states.json() == {
        "truncated": False,
        "states": [
            {
                "documentId": str(document_id),
                "courseId": payload["courseId"],
                "processingVersion": 0,
                "embeddingModel": "hashing-local-v1",
                "vectorDimension": 64,
                "chunkCount": indexed.json()["chunkCount"],
                "storedChunkCount": indexed.json()["chunkCount"],
            }
        ],
    }

    client.delete(f"/internal/documents/{document_id}/index", headers=TOKEN_HEADER)
    emptied = client.get("/internal/documents/index-state", headers=TOKEN_HEADER)

    assert emptied.json()["states"] == []
