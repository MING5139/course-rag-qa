"""M3 real three-service smoke test. Requires backend, RAG service and PostgreSQL/pgvector."""
from __future__ import annotations

import json
import os
import tempfile
import time
import uuid
from pathlib import Path

import psycopg
import pymupdf as fitz
import requests
from docx import Document as DocxDocument
from pptx import Presentation

BASE_URL = os.getenv("M3_BASE_URL", "http://127.0.0.1:8080/api").rstrip("/")
RAG_URL = os.getenv("M3_RAG_URL", "http://127.0.0.1:8000").rstrip("/")
TEACHER_PASSWORD = os.environ["M3_TEACHER_PASSWORD"]
STATE_FILE = Path(os.environ["M3_STATE_FILE"])
VERIFY_ONLY = os.getenv("M3_VERIFY_ONLY") == "1"
DATABASE_URL = os.getenv(
    "M3_DATABASE_URL",
    os.getenv(
        "RAG_DATABASE_URL",
        "postgresql://course_rag:course_rag_local@127.0.0.1:5432/course_rag_qa",
    ),
).replace("postgresql+psycopg://", "postgresql://", 1)
EMBEDDING_MODEL = os.getenv("EMBEDDING_MODEL", "hashing-local-v1")
EMBEDDING_DIMENSION = int(os.getenv("EMBEDDING_DIMENSION", "64"))
MIME_TYPES = {
    ".pdf": "application/pdf",
    ".docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    ".pptx": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
}


def login(username: str, password: str) -> str:
    response = requests.post(
        f"{BASE_URL}/auth/login",
        json={"username": username, "password": password},
        timeout=30,
    )
    assert response.status_code == 200, response.text
    return response.json()["token"]


def request(method: str, path: str, token: str, expected: int, **kwargs) -> requests.Response:
    response = requests.request(
        method,
        f"{BASE_URL}{path}",
        headers={"Authorization": f"Bearer {token}"},
        timeout=120,
        **kwargs,
    )
    assert response.status_code == expected, f"{method} {path}: {response.status_code} {response.text}"
    return response


def upload(course_id: str, token: str, path: Path, expected: int = 202) -> dict | None:
    with path.open("rb") as source:
        response = request(
            "POST",
            f"/courses/{course_id}/documents",
            token,
            expected,
            files={"file": (path.name, source, MIME_TYPES[path.suffix])},
        )
    return response.json() if expected == 202 else None


def wait_ready(course_id: str, token: str, document_id: str) -> dict:
    deadline = time.monotonic() + 120
    while time.monotonic() < deadline:
        documents = request("GET", f"/courses/{course_id}/documents", token, 200).json()
        document = next(item for item in documents if item["id"] == document_id)
        if document["status"] == "READY":
            assert document["chunkCount"] > 0
            return document
        if document["status"] == "FAILED":
            raise AssertionError(f"Document failed: {document['failureReason']}")
        time.sleep(0.2)
    raise AssertionError(f"Document did not become READY: {document_id}")


def create_documents(directory: Path) -> dict[str, Path]:
    marker = uuid.uuid4().hex
    pdf = directory / "chapter.pdf"
    pdf_document = fitz.open()
    page = pdf_document.new_page()
    page.insert_text((72, 72), f"M3 PDF {marker}: processes are units of resource allocation.")
    pdf_document.save(pdf)
    pdf_document.close()

    docx = directory / "chapter.docx"
    word_document = DocxDocument()
    word_document.add_heading(f"M3 DOCX chapter {marker}", level=1)
    word_document.add_paragraph("Process scheduling selects the next thread for CPU execution.")
    word_document.save(docx)

    pptx = directory / "slides.pptx"
    presentation = Presentation()
    slide = presentation.slides.add_slide(presentation.slide_layouts[1])
    slide.shapes.title.text = f"M3 PPTX chapter {marker}"
    slide.placeholders[1].text = "Virtual memory provides an isolated address space for each process."
    presentation.save(pptx)

    extra_pdf = directory / "delete.pdf"
    extra_document = fitz.open()
    extra_page = extra_document.new_page()
    extra_page.insert_text((72, 72), f"Disposable vector index document {uuid.uuid4()}")
    extra_document.save(extra_pdf)
    extra_document.close()
    return {"pdf": pdf, "docx": docx, "pptx": pptx, "extra": extra_pdf}


def document_chunks(document_id: str) -> list[dict]:
    with psycopg.connect(DATABASE_URL) as connection:
        rows = connection.execute(
            """
            SELECT chunk_id, chunk_index, content, source_location,
                   embedding_model, vector_dimension, rag.vector_dims(embedding)
            FROM rag.document_chunks WHERE document_id = %s ORDER BY chunk_index
            """,
            (document_id,),
        ).fetchall()
    return [
        {
            "chunkId": str(row[0]), "chunkIndex": row[1], "content": row[2],
            "sourceLocation": row[3], "model": row[4], "dimension": row[5],
            "actualDimension": row[6],
        }
        for row in rows
    ]


def assert_real_index(course_id: str, document_ids: list[str]) -> dict[str, int]:
    counts = {}
    for document_id in document_ids:
        chunks = document_chunks(document_id)
        assert chunks, document_id
        assert [item["chunkIndex"] for item in chunks] == list(range(len(chunks)))
        assert all(item["model"] == EMBEDDING_MODEL for item in chunks)
        assert all(item["dimension"] == EMBEDDING_DIMENSION for item in chunks)
        assert all(item["actualDimension"] == EMBEDDING_DIMENSION for item in chunks)
        counts[document_id] = len(chunks)
    with psycopg.connect(DATABASE_URL) as connection:
        for document_id in document_ids:
            stored_count = connection.execute(
                "SELECT chunk_count FROM rag.document_index_state WHERE document_id = %s",
                (document_id,),
            ).fetchone()[0]
            assert stored_count == counts[document_id]
    return counts


def assert_source_locations(document_ids: list[str]) -> None:
    pdf, docx, pptx = (document_chunks(document_id) for document_id in document_ids)
    assert all(item["sourceLocation"]["pageNumber"] == 1 for item in pdf)
    assert all(item["sourceLocation"]["paragraphStart"] is not None for item in docx)
    assert any(item["sourceLocation"]["headingLevel"] == 1 for item in docx)
    assert all(item["sourceLocation"]["slideNumber"] == 1 for item in pptx)


def assert_not_searchable(course_id: str, deleted_document_id: str) -> None:
    query_vector = "[" + ",".join(["1"] + ["0"] * (EMBEDDING_DIMENSION - 1)) + "]"
    with psycopg.connect(DATABASE_URL) as connection:
        rows = connection.execute(
            """
            SELECT document_id FROM rag.document_chunks
            WHERE course_id = %s AND embedding_model = %s AND vector_dimension = %s
            ORDER BY embedding OPERATOR(rag.<=>) %s::rag.vector LIMIT 20
            """,
            (course_id, EMBEDDING_MODEL, EMBEDDING_DIMENSION, query_vector),
        ).fetchall()
    assert all(str(row[0]) != deleted_document_id for row in rows)


def save_state(course_id: str, document_ids: list[str]) -> None:
    STATE_FILE.write_text(
        json.dumps({"courseId": course_id, "documentIds": document_ids}),
        encoding="utf-8",
    )


def verify_and_cleanup(teacher_token: str) -> None:
    state = json.loads(STATE_FILE.read_text(encoding="utf-8"))
    course_id = state["courseId"]
    document_ids = state["documentIds"]
    courses = request("GET", "/courses?page=0&size=100", teacher_token, 200).json()["items"]
    assert any(course["id"] == course_id for course in courses)
    documents = request("GET", f"/courses/{course_id}/documents", teacher_token, 200).json()
    assert {item["id"] for item in documents} == set(document_ids)
    assert all(item["status"] == "READY" and item["chunkCount"] > 0 for item in documents)
    assert_real_index(course_id, document_ids)
    for document_id in document_ids:
        request("DELETE", f"/documents/{document_id}", teacher_token, 204)
        assert document_chunks(document_id) == []
    request("DELETE", f"/courses/{course_id}", teacher_token, 204)
    STATE_FILE.unlink()
    print(json.dumps({"restartPersistence": True, "cleanup": True, "documents": len(documents)}))


def main() -> None:
    rag_health = requests.get(f"{RAG_URL}/internal/health", timeout=10)
    assert rag_health.status_code == 200 and rag_health.json()["version"] == "0.3.0"
    teacher_token = login("teacher", TEACHER_PASSWORD)
    if VERIFY_ONLY:
        verify_and_cleanup(teacher_token)
        return
    with tempfile.TemporaryDirectory(prefix="course-rag-m3-") as temporary_directory:
        paths = create_documents(Path(temporary_directory))
        course = request(
            "POST", "/courses", teacher_token, 201,
            json={"name": f"M3 联调课程 {uuid.uuid4()}", "description": "真实解析、向量建库与删除"},
        ).json()
        course_id = course["id"]
        document_ids: list[str] = []
        save_state(course_id, document_ids)
        for key in ("pdf", "docx", "pptx"):
            document = upload(course_id, teacher_token, paths[key])
            ready = wait_ready(course_id, teacher_token, document["id"])
            document_ids.append(ready["id"])
            save_state(course_id, document_ids)
        assert_source_locations(document_ids)
        before = assert_real_index(course_id, document_ids)

        renamed_pdf = paths["pdf"].with_name("renamed.pdf")
        renamed_pdf.write_bytes(paths["pdf"].read_bytes())
        upload(course_id, teacher_token, renamed_pdf, expected=409)
        forged_pdf = paths["pdf"].with_name("forged.pdf")
        forged_pdf.write_text("not a real PDF", encoding="utf-8")
        upload(course_id, teacher_token, forged_pdf, expected=422)

        old_chunk_ids = {item["chunkId"] for item in document_chunks(document_ids[0])}
        reparsed = request("POST", f"/documents/{document_ids[0]}/reparse", teacher_token, 202).json()
        assert reparsed["retryCount"] == 1
        wait_ready(course_id, teacher_token, document_ids[0])
        after = assert_real_index(course_id, document_ids)
        assert after[document_ids[0]] == before[document_ids[0]]
        assert old_chunk_ids.isdisjoint({item["chunkId"] for item in document_chunks(document_ids[0])})

        disposable = upload(course_id, teacher_token, paths["extra"])
        wait_ready(course_id, teacher_token, disposable["id"])
        request("DELETE", f"/documents/{disposable['id']}", teacher_token, 204)
        assert document_chunks(disposable["id"]) == []
        assert_not_searchable(course_id, disposable["id"])
        request("DELETE", f"/courses/{course_id}", teacher_token, 409)
        save_state(course_id, document_ids)
        print(json.dumps({
            "created": True, "formats": ["PDF", "DOCX", "PPTX"], "realVectors": True,
            "sourceLocations": True, "reparseWithoutDuplicates": True, "deleteNotSearchable": True,
            "chunkCounts": list(after.values()), "courseId": course_id,
        }, ensure_ascii=False))


if __name__ == "__main__":
    main()
