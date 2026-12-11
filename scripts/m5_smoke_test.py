"""M5 real feedback smoke test on a grounded glm-5.4 answer."""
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

BASE_URL = os.getenv("M5_BASE_URL", "http://127.0.0.1:8080/api").rstrip("/")
RAG_URL = os.getenv("M5_RAG_URL", "http://127.0.0.1:8000").rstrip("/")
TEACHER_PASSWORD = os.environ["M5_TEACHER_PASSWORD"]
STUDENT_PASSWORD = os.environ["M5_STUDENT_PASSWORD"]
EXPECTED_MODEL = os.getenv("M5_LLM_MODEL", "glm-5.4")
CLEANUP = os.getenv("M5_CLEANUP", "0") == "1"
DATABASE_URL = os.getenv(
    "M5_DATABASE_URL",
    "postgresql://course_rag:course_rag_local@127.0.0.1:5432/course_rag_qa",
).replace("postgresql+psycopg://", "postgresql://", 1)


def login(username: str, password: str) -> str:
    response = requests.post(
        f"{BASE_URL}/auth/login", json={"username": username, "password": password}, timeout=30
    )
    assert response.status_code == 200, response.text
    return response.json()["token"]


def request(method: str, path: str, token: str, expected: int, **kwargs) -> requests.Response:
    response = requests.request(
        method, f"{BASE_URL}{path}", headers={"Authorization": f"Bearer {token}"},
        timeout=300, **kwargs,
    )
    assert response.status_code == expected, f"{method} {path}: {response.status_code} {response.text}"
    return response


def create_course(token: str) -> dict:
    return request(
        "POST", "/courses", token, 201,
        json={"name": f"M5 feedback {uuid.uuid4()}", "description": "真实反馈纵向验收"},
    ).json()


def make_pdf(path: Path) -> None:
    document = fitz.open()
    page = document.new_page()
    page.insert_textbox(
        (72, 72, 520, 720),
        "Operating systems. A process is an executing program with its own isolated virtual "
        "address space. Threads within the same process share that address space but have "
        "separate registers and stacks. The operating system schedules threads for execution.",
        fontsize=11,
    )
    document.save(path)
    document.close()


def remove_conversations(course_ids: list[str]) -> None:
    with psycopg.connect(DATABASE_URL) as connection, connection.transaction():
        connection.execute(
            "DELETE FROM business.messages WHERE conversation_id IN "
            "(SELECT id FROM business.conversations WHERE course_id = ANY(%s))", (course_ids,)
        )
        connection.execute(
            "DELETE FROM business.conversations WHERE course_id = ANY(%s)", (course_ids,)
        )


def main() -> None:
    assert requests.get(f"{RAG_URL}/internal/health", timeout=10).status_code == 200
    teacher_token = login("teacher", TEACHER_PASSWORD)
    student_token = login("student", STUDENT_PASSWORD)
    course_ids: list[str] = []
    document_id: str | None = None

    with tempfile.TemporaryDirectory(prefix="course-rag-m5-") as directory:
        pdf = Path(directory) / "feedback-source.pdf"
        make_pdf(pdf)
        try:
            course = create_course(teacher_token)
            empty_course = create_course(teacher_token)
            course_ids = [course["id"], empty_course["id"]]
            with pdf.open("rb") as source:
                document = request(
                    "POST", f"/courses/{course['id']}/documents", teacher_token, 202,
                    files={"file": (pdf.name, source, "application/pdf")},
                ).json()
            document_id = document["id"]
            deadline = time.monotonic() + 180
            while time.monotonic() < deadline:
                documents = request(
                    "GET", f"/courses/{course['id']}/documents", teacher_token, 200
                ).json()
                current = next(item for item in documents if item["id"] == document_id)
                if current["status"] == "READY":
                    break
                if current["status"] == "FAILED":
                    raise AssertionError(current["failureReason"])
                time.sleep(0.5)
            else:
                raise AssertionError("Document did not become READY within 180 seconds")

            conversation = request(
                "POST", "/conversations", student_token, 201, json={"courseId": course["id"]}
            ).json()
            question = "What is a process, and how is its address space isolated?"
            answer = request(
                "POST", f"/conversations/{conversation['id']}/questions", student_token, 200,
                json={"content": question},
            ).json()
            assistant = answer["assistantMessage"]
            assert assistant["model"] == EXPECTED_MODEL and not assistant["refusal"]
            assert assistant["feedback"] is None
            message_id = assistant["id"]

            up = request(
                "POST", f"/messages/{message_id}/feedback", student_token, 200,
                json={"rating": "UP", "reason": None, "comment": None},
            ).json()
            assert up["rating"] == "UP" and up["reason"] is None
            down = request(
                "POST", f"/messages/{message_id}/feedback", student_token, 200,
                json={"rating": "DOWN", "reason": "CITATION_MISMATCH", "comment": "请检查引用与结论的对应关系"},
            ).json()
            assert down["rating"] == "DOWN" and down["reason"] == "CITATION_MISMATCH"

            history = request(
                "GET", f"/conversations/{conversation['id']}/messages", student_token, 200
            ).json()
            restored = next(item for item in history if item["id"] == message_id)
            assert restored["feedback"]["rating"] == "DOWN"
            assert restored["feedback"]["comment"] == "请检查引用与结论的对应关系"

            records = request(
                "GET", f"/feedback?courseId={course['id']}&rating=DOWN&page=0&size=20",
                teacher_token, 200,
            ).json()
            assert records["totalElements"] == 1
            record = records["items"][0]
            assert record["messageId"] == message_id and record["answer"] == assistant["content"]
            assert record["question"] == question
            assert record["courseName"] == course["name"] and record["studentName"]
            unfiltered = request("GET", "/feedback", teacher_token, 200).json()
            unfiltered_record = next(item for item in unfiltered["items"] if item["messageId"] == message_id)
            assert unfiltered_record["question"] == question
            assert request(
                "GET", f"/feedback?courseId={empty_course['id']}&page=0&size=20", teacher_token, 200
            ).json()["totalElements"] == 0
            request("POST", f"/messages/{message_id}/feedback", teacher_token, 403, json={"rating": "UP"})
            request("GET", "/feedback", student_token, 403)
            request(
                "POST", f"/messages/{answer['userMessage']['id']}/feedback", student_token, 422,
                json={"rating": "UP"},
            )

            request("DELETE", f"/documents/{document_id}", teacher_token, 204)
            document_id = None
            print(json.dumps({
                "realModel": EXPECTED_MODEL,
                "upToDownUpdate": True,
                "feedbackRestoredInHistory": True,
                "teacherCourseAndRatingFilters": True,
                "teacherUnfilteredQuery": True,
                "precedingUserQuestionIncluded": True,
                "teacherReadAndStudentWritePermissions": True,
                "userMessageRejected": True,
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
