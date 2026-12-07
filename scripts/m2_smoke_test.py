"""Reusable M2 smoke test. Requires running backend and M2 RAG contract service."""
from __future__ import annotations

import json
import os
import time
import uuid
from pathlib import Path

import pymupdf as fitz
import requests
from docx import Document as DocxDocument
from pptx import Presentation

BASE_URL = os.getenv("M2_BASE_URL", "http://127.0.0.1:8080/api").rstrip("/")
TEACHER_PASSWORD = os.environ["M2_TEACHER_PASSWORD"]
STUDENT_PASSWORD = os.environ["M2_STUDENT_PASSWORD"]
STATE_FILE = Path(os.environ["M2_STATE_FILE"])
VERIFY_ONLY = os.getenv("M2_VERIFY_ONLY") == "1"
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
        timeout=45,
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
    deadline = time.monotonic() + 45
    while time.monotonic() < deadline:
        documents = request("GET", f"/courses/{course_id}/documents", token, 200).json()
        document = next(item for item in documents if item["id"] == document_id)
        if document["status"] == "READY":
            return document
        if document["status"] == "FAILED":
            raise AssertionError(f"Document failed: {document['failureReason']}")
        time.sleep(0.1)
    raise AssertionError(f"Document did not become READY: {document_id}")


def create_documents(directory: Path) -> dict[str, Path]:
    pdf = directory / "chapter.pdf"
    pdf_document = fitz.open()
    page = pdf_document.new_page()
    page.insert_text((72, 72), "M2 real PDF smoke test: process and thread")
    pdf_document.save(pdf)
    pdf_document.close()

    docx = directory / "chapter.docx"
    word_document = DocxDocument()
    word_document.add_heading("M2 real DOCX smoke test", level=1)
    word_document.add_paragraph("Process scheduling and memory management")
    word_document.save(docx)

    pptx = directory / "slides.pptx"
    presentation = Presentation()
    slide = presentation.slides.add_slide(presentation.slide_layouts[1])
    slide.shapes.title.text = "M2 real PPTX smoke test"
    slide.placeholders[1].text = "Process and thread"
    presentation.save(pptx)

    extra_pdf = directory / "delete.pdf"
    extra_document = fitz.open()
    extra_page = extra_document.new_page()
    extra_page.insert_text((72, 72), f"Disposable document {uuid.uuid4()}")
    extra_document.save(extra_pdf)
    extra_document.close()
    return {"pdf": pdf, "docx": docx, "pptx": pptx, "extra": extra_pdf}


def verify_and_cleanup(teacher_token: str) -> None:
    state = json.loads(STATE_FILE.read_text(encoding="utf-8"))
    course_id = state["courseId"]
    courses = request("GET", "/courses?page=0&size=100", teacher_token, 200).json()["items"]
    assert any(course["id"] == course_id for course in courses)
    documents = request("GET", f"/courses/{course_id}/documents", teacher_token, 200).json()
    assert {item["id"] for item in documents} == set(state["documentIds"])
    assert all(item["status"] == "READY" for item in documents)
    for document_id in state["documentIds"]:
        request("DELETE", f"/documents/{document_id}", teacher_token, 204)
    request("DELETE", f"/courses/{course_id}", teacher_token, 204)
    STATE_FILE.unlink()
    print(json.dumps({"restartPersistence": True, "cleanup": True, "documents": len(documents)}))


def main() -> None:
    teacher_token = login("teacher", TEACHER_PASSWORD)
    if VERIFY_ONLY:
        verify_and_cleanup(teacher_token)
        return
    student_token = login("student", STUDENT_PASSWORD)
    import tempfile

    with tempfile.TemporaryDirectory(prefix="course-rag-m2-") as temporary_directory:
        paths = create_documents(Path(temporary_directory))
        course = request(
            "POST",
            "/courses",
            teacher_token,
            201,
            json={"name": f"M2 联调课程 {uuid.uuid4()}", "description": "真实三类文件与状态闭环"},
        ).json()
        course_id = course["id"]
        assert "storagePath" not in json.dumps(course)

        student_courses = request("GET", "/courses?page=0&size=100", student_token, 200).json()["items"]
        assert any(item["id"] == course_id for item in student_courses)
        request("POST", "/courses", student_token, 403, json={"name": "越权课程", "description": ""})
        request("GET", f"/courses/{course_id}/documents", student_token, 403)

        document_ids: list[str] = []
        for key in ("pdf", "docx", "pptx"):
            document = upload(course_id, teacher_token, paths[key])
            assert document["status"] == "PENDING"
            assert "storagePath" not in document and "contentHash" not in document
            ready = wait_ready(course_id, teacher_token, document["id"])
            document_ids.append(ready["id"])

        renamed_pdf = paths["pdf"].with_name("renamed.pdf")
        renamed_pdf.write_bytes(paths["pdf"].read_bytes())
        upload(course_id, teacher_token, renamed_pdf, expected=409)

        forged_pdf = paths["pdf"].with_name("forged.pdf")
        forged_pdf.write_text("not a real PDF", encoding="utf-8")
        upload(course_id, teacher_token, forged_pdf, expected=422)

        reparsed = request("POST", f"/documents/{document_ids[0]}/reparse", teacher_token, 202).json()
        assert reparsed["retryCount"] == 1
        assert wait_ready(course_id, teacher_token, document_ids[0])["retryCount"] == 1

        disposable = upload(course_id, teacher_token, paths["extra"])
        wait_ready(course_id, teacher_token, disposable["id"])
        request("DELETE", f"/documents/{disposable['id']}", teacher_token, 204)
        request("DELETE", f"/courses/{course_id}", teacher_token, 409)

        STATE_FILE.write_text(
            json.dumps({"courseId": course_id, "documentIds": document_ids}, ensure_ascii=False),
            encoding="utf-8",
        )
        print(json.dumps({"created": True, "formats": ["PDF", "DOCX", "PPTX"], "reparse": True,
                          "duplicateRejected": True, "forgedRejected": True, "delete": True,
                          "studentReadOnly": True, "courseId": course_id}, ensure_ascii=False))


if __name__ == "__main__":
    main()
