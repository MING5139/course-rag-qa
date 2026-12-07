import uuid
from pathlib import Path

from fastapi.testclient import TestClient

from app.main import app

client = TestClient(app)
TOKEN_HEADER = {"X-Internal-Service-Token": "local-rag-internal-token-change-me"}


def index_payload(document_id: uuid.UUID, storage_path: Path) -> dict[str, str]:
    return {
        "courseId": str(uuid.uuid4()),
        "documentId": str(document_id),
        "storagePath": str(storage_path),
        "originalName": "chapter.pdf",
        "contentHash": "a" * 64,
        "embeddingModel": "m2-contract-stub",
    }


def test_index_contract_requires_internal_token(tmp_path: Path) -> None:
    document_id = uuid.uuid4()
    document = tmp_path / "chapter.pdf"
    document.write_bytes(b"%PDF-contract")

    response = client.post(
        f"/internal/documents/{document_id}/index",
        json=index_payload(document_id, document),
    )

    assert response.status_code == 401


def test_index_contract_returns_ready_for_accessible_document(tmp_path: Path) -> None:
    document_id = uuid.uuid4()
    document = tmp_path / "chapter.pdf"
    document.write_bytes(b"%PDF-contract")

    response = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, document),
    )

    assert response.status_code == 200
    assert response.json() == {
        "documentId": str(document_id),
        "status": "READY",
        "chunkCount": 0,
        "embeddingModel": "m2-contract-stub",
        "vectorDimension": 0,
    }


def test_index_contract_rejects_missing_document(tmp_path: Path) -> None:
    document_id = uuid.uuid4()

    response = client.post(
        f"/internal/documents/{document_id}/index",
        headers=TOKEN_HEADER,
        json=index_payload(document_id, tmp_path / "missing.pdf"),
    )

    assert response.status_code == 422


def test_delete_contract_is_idempotent_and_requires_token() -> None:
    path = f"/internal/documents/{uuid.uuid4()}/index"

    assert client.delete(path).status_code == 401
    assert client.delete(path, headers=TOKEN_HEADER).status_code == 204
    assert client.delete(path, headers=TOKEN_HEADER).status_code == 204
