"""M4 real three-service QA smoke test using configured Embedding and LLM providers."""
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

BASE_URL = os.getenv("M4_BASE_URL", "http://127.0.0.1:8080/api").rstrip("/")
RAG_URL = os.getenv("M4_RAG_URL", "http://127.0.0.1:8000").rstrip("/")
TEACHER_PASSWORD = os.environ["M4_TEACHER_PASSWORD"]
STUDENT_PASSWORD = os.environ["M4_STUDENT_PASSWORD"]
EXPECTED_MODEL = os.getenv("M4_LLM_MODEL", "glm-5.4")
CLEANUP = os.getenv("M4_CLEANUP", "0") == "1"
DATABASE_URL = os.getenv(
    "M4_DATABASE_URL",
    "postgresql://course_rag:course_rag_local@127.0.0.1:5432/course_rag_qa",
).replace("postgresql+psycopg://", "postgresql://", 1)
REFUSAL = "未在当前课程资料中找到足够依据，请调整问题或联系教师补充资料。"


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
        timeout=300,
        **kwargs,
    )
    assert response.status_code == expected, f"{method} {path}: {response.status_code} {response.text}"
    return response


def create_course(token: str, label: str) -> dict:
    return request(
        "POST", "/courses", token, 201,
        json={"name": f"M4 {label} {uuid.uuid4()}", "description": "真实模型可溯源问答验收"},
    ).json()


def create_conversation(course_id: str, token: str) -> dict:
    return request("POST", "/conversations", token, 201, json={"courseId": course_id}).json()


def ask(conversation_id: str, token: str, content: str) -> dict:
    return request(
        "POST", f"/conversations/{conversation_id}/questions", token, 200,
        json={"content": content},
    ).json()


def assert_grounded(result: dict, document_id: str) -> None:
    assistant = result["assistantMessage"]
    assert assistant["refusal"] is False, assistant
    assert assistant["model"] == EXPECTED_MODEL, assistant["model"]
    assert assistant["citations"], assistant
    numbers = []
    for citation in assistant["citations"]:
        assert citation["documentId"] == document_id
        assert citation["chunkId"] and citation["excerpt"] and citation["location"]
        assert citation["documentName"].endswith(".pdf")
        assert f"[{citation['number']}]" in assistant["content"]
        numbers.append(citation["number"])
    assert len(numbers) == len(set(numbers))


def assert_refusal(result: dict) -> None:
    assistant = result["assistantMessage"]
    assert assistant["refusal"] is True, assistant
    assert assistant["content"] == REFUSAL, assistant
    assert assistant["citations"] == [], assistant


def make_pdf(path: Path) -> None:
    document = fitz.open()
    pages = [
        (
            "Operating systems: process fundamentals. A process is an executing program. "
            "Each process has its own isolated virtual address space, so one process cannot directly "
            "read or modify another process's memory. The operating system allocates resources to processes."
        ),
        (
            "Threads and scheduling. A thread is an execution unit within a process. Threads belonging "
            "to the same process share the process address space, code, and open files, while each thread "
            "has its own registers and stack. Switching threads in one process is usually cheaper than "
            "switching processes because the address space does not need to be replaced."
        ),
        (
            "Virtual memory gives each process a private address space. The memory management unit and "
            "page tables translate virtual addresses to physical addresses. Demand paging loads pages "
            "when they are accessed, and a page fault occurs when a required page is not resident."
        ),
    ]
    for content in pages:
        page = document.new_page()
        page.insert_textbox((72, 72, 520, 720), content, fontsize=11)
    document.save(path)
    document.close()


def stored_messages(conversation_id: str) -> list[tuple[str, str]]:
    with psycopg.connect(DATABASE_URL) as connection:
        return connection.execute(
            "SELECT role, citations::text FROM business.messages WHERE conversation_id = %s "
            "ORDER BY created_at, id",
            (conversation_id,),
        ).fetchall()


def remove_conversations(course_ids: list[str]) -> None:
    with psycopg.connect(DATABASE_URL) as connection, connection.transaction():
        connection.execute(
            "DELETE FROM business.messages WHERE conversation_id IN "
            "(SELECT id FROM business.conversations WHERE course_id = ANY(%s))",
            (course_ids,),
        )
        connection.execute(
            "DELETE FROM business.conversations WHERE course_id = ANY(%s)", (course_ids,)
        )


def main() -> None:
    rag_health = requests.get(f"{RAG_URL}/internal/health", timeout=10)
    assert rag_health.status_code == 200
    teacher_token = login("teacher", TEACHER_PASSWORD)
    student_token = login("student", STUDENT_PASSWORD)
    course_ids: list[str] = []
    document_id: str | None = None

    with tempfile.TemporaryDirectory(prefix="course-rag-m4-") as directory:
        pdf = Path(directory) / "operating-systems.pdf"
        make_pdf(pdf)
        try:
            course = create_course(teacher_token, "grounded")
            empty_course = create_course(teacher_token, "empty")
            course_ids = [course["id"], empty_course["id"]]
            with pdf.open("rb") as source:
                uploaded = request(
                    "POST", f"/courses/{course['id']}/documents", teacher_token, 202,
                    files={"file": (pdf.name, source, "application/pdf")},
                ).json()
            document_id = uploaded["id"]
            deadline = time.monotonic() + 180
            while time.monotonic() < deadline:
                documents = request(
                    "GET", f"/courses/{course['id']}/documents", teacher_token, 200
                ).json()
                current = next(item for item in documents if item["id"] == document_id)
                if current["status"] == "READY":
                    assert current["chunkCount"] > 0
                    break
                if current["status"] == "FAILED":
                    raise AssertionError(current["failureReason"])
                time.sleep(0.5)
            else:
                raise AssertionError("Document did not become READY within 180 seconds")

            conversation = create_conversation(course["id"], student_token)
            conversation_id = conversation["id"]
            first = ask(conversation_id, student_token, "How do processes and threads differ in address-space ownership?")
            assert_grounded(first, document_id)
            second = ask(conversation_id, student_token, "Why is switching between them usually cheaper?")
            assert_grounded(second, document_id)
            unrelated = ask(conversation_id, student_token, "What is the chemical mechanism of photosynthesis?")
            assert_refusal(unrelated)

            empty_conversation = create_conversation(empty_course["id"], student_token)
            cross_course = ask(
                empty_conversation["id"], student_token,
                "Use any process material from another course to explain threads.",
            )
            assert_refusal(cross_course)
            request(
                "POST", f"/conversations/{conversation_id}/questions", teacher_token, 403,
                json={"content": "Teachers cannot ask as this student"},
            )

            history = request(
                "GET", f"/conversations/{conversation_id}/messages", student_token, 200
            ).json()
            assert len(history) == 6
            assert history[-1]["refusal"] is True
            persisted = stored_messages(conversation_id)
            assert len(persisted) == 6
            assert any(role == "ASSISTANT" and citations != "[]" for role, citations in persisted)
            teacher_history = request(
                "GET", f"/conversations/{conversation_id}/messages", teacher_token, 200
            ).json()
            assert teacher_history == history

            request("DELETE", f"/documents/{document_id}", teacher_token, 204)
            history_after_delete = request(
                "GET", f"/conversations/{conversation_id}/messages", student_token, 200
            ).json()
            assert history_after_delete[1]["citations"] == first["assistantMessage"]["citations"]
            after_delete = ask(conversation_id, student_token, "Explain processes from the deleted material.")
            assert_refusal(after_delete)
            document_id = None
            print(json.dumps({
                "realModel": EXPECTED_MODEL,
                "groundedAnswers": 2,
                "followUp": True,
                "refusals": 3,
                "citationSnapshotsPersisted": True,
                "jsonbMessagesRead": 6,
                "crossCourseIsolation": True,
                "historyAfterDocumentDelete": True,
                "teacherReadAndStudentWritePermissions": True,
            }, ensure_ascii=False))
        finally:
            if CLEANUP:
                if document_id:
                    request("DELETE", f"/documents/{document_id}", teacher_token, 204)
                remove_conversations(course_ids)
                for course_id in course_ids:
                    request("DELETE", f"/courses/{course_id}", teacher_token, 204)


if __name__ == "__main__":
    main()
