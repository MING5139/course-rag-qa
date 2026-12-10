import uuid

from fastapi.testclient import TestClient

from app.main import app, get_qa_service


class FakeQaService:
    def answer(self, course_id, question, history, ready_document_ids):
        return {
            "answer": "依据回答 [1]",
            "refusal": False,
            "model": "glm-test",
            "citations": [{
                "number": 1,
                "chunkId": str(uuid.uuid4()),
                "documentId": ready_document_ids[0],
                "documentName": "chapter.pdf",
                "location": "第 1 页",
                "excerpt": "真实原文",
            }],
        }


def payload() -> dict:
    return {
        "courseId": str(uuid.uuid4()),
        "question": "什么是进程？",
        "history": [],
        "readyDocumentIds": [str(uuid.uuid4())],
    }


def test_qa_contract_requires_internal_token_and_valid_question() -> None:
    app.dependency_overrides[get_qa_service] = lambda: FakeQaService()
    try:
        with TestClient(app) as client:
            assert client.post("/internal/qa", json=payload()).status_code == 401
            invalid = payload()
            invalid["question"] = "   "
            assert client.post(
                "/internal/qa", json=invalid,
                headers={"X-Internal-Service-Token": "local-rag-internal-token-change-me"},
            ).status_code == 422
            response = client.post(
                "/internal/qa", json=payload(),
                headers={"X-Internal-Service-Token": "local-rag-internal-token-change-me"},
            )
    finally:
        app.dependency_overrides.clear()

    assert response.status_code == 200
    assert response.json()["citations"][0]["number"] == 1
    assert response.json()["citations"][0]["excerpt"] == "真实原文"
