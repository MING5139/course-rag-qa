"""Run the M6 manual evaluation set against the real backend, RAG service and model.

Usage:

    python evaluation/run_evaluation.py run
    python evaluation/run_evaluation.py summarize evaluation/results/<run>.json

Required environment variables: EVAL_TEACHER_PASSWORD and EVAL_STUDENT_PASSWORD.
The script never reads or prints model API keys; the RAG service must already be
started with the real embedding and chat model configuration. The backend must be
started against the same database as EVAL_DATABASE_URL (default: the dedicated
``course_rag_qa_eval_e2e`` database), never the development database.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import time
import uuid
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import psycopg
import pymupdf
import requests
from docx import Document
from pptx import Presentation

ROOT = Path(__file__).resolve().parent
DOCUMENTS = ROOT / "documents"
QUESTIONS = ROOT / "questions.json"
RESULTS = ROOT / "results"

BASE_URL = os.getenv("EVAL_BASE_URL", "http://127.0.0.1:8080/api").rstrip("/")
RAG_URL = os.getenv("EVAL_RAG_URL", "http://127.0.0.1:8000").rstrip("/")
TEACHER_USERNAME = os.getenv("EVAL_TEACHER_USERNAME", "teacher")
STUDENT_USERNAME = os.getenv("EVAL_STUDENT_USERNAME", "student")
TEACHER_PASSWORD = os.environ.get("EVAL_TEACHER_PASSWORD", "")
STUDENT_PASSWORD = os.environ.get("EVAL_STUDENT_PASSWORD", "")
DATABASE_URL = os.getenv(
    "EVAL_DATABASE_URL",
    "postgresql://course_rag:course_rag_local@127.0.0.1:5432/course_rag_qa_eval_e2e",
).replace("postgresql+psycopg://", "postgresql://", 1)
CLEANUP = os.getenv("EVAL_CLEANUP", "1") == "1"

MIME_TYPES = {
    ".pdf": "application/pdf",
    ".docx": "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
    ".pptx": "application/vnd.openxmlformats-officedocument.presentationml.presentation",
}


def normalize(text: str) -> str:
    return re.sub(r"\s+", "", text)


def login(username: str, password: str) -> str:
    response = requests.post(
        f"{BASE_URL}/auth/login",
        json={"username": username, "password": password},
        timeout=30,
    )
    response.raise_for_status()
    return response.json()["token"]


def request(method: str, path: str, token: str, expected: int, **kwargs: Any) -> requests.Response:
    response = requests.request(
        method,
        f"{BASE_URL}{path}",
        headers={"Authorization": f"Bearer {token}"},
        timeout=600,
        **kwargs,
    )
    if response.status_code != expected:
        raise AssertionError(f"{method} {path}: {response.status_code} {response.text}")
    return response


def document_text(path: Path) -> str:
    suffix = path.suffix.lower()
    if suffix == ".pdf":
        with pymupdf.open(path) as document:
            return "".join(page.get_text() for page in document)
    if suffix == ".docx":
        return "\n".join(paragraph.text for paragraph in Document(path).paragraphs)
    if suffix == ".pptx":
        texts = []
        for slide in Presentation(path).slides:
            for shape in slide.shapes:
                if shape.has_text_frame:
                    texts.append(shape.text_frame.text)
        return "\n".join(texts)
    raise ValueError(f"不支持的文档类型：{path}")


def create_course(token: str, name: str) -> dict:
    return request(
        "POST",
        "/courses",
        token,
        201,
        json={"name": name, "description": "M6 人工评测课程"},
    ).json()


def upload_document(token: str, course_id: str, path: Path) -> dict:
    with path.open("rb") as source:
        return request(
            "POST",
            f"/courses/{course_id}/documents",
            token,
            202,
            files={"file": (path.name, source, MIME_TYPES[path.suffix.lower()])},
        ).json()


def wait_until_ready(token: str, course_id: str, document_id: str, timeout: int = 600) -> dict:
    deadline = time.monotonic() + timeout
    while time.monotonic() < deadline:
        documents = request("GET", f"/courses/{course_id}/documents", token, 200).json()
        current = next(item for item in documents if item["id"] == document_id)
        if current["status"] == "READY":
            return current
        if current["status"] == "FAILED":
            raise AssertionError(f"资料建库失败：{current['failureReason']}")
        time.sleep(1)
    raise AssertionError("资料在超时时间内没有变为 READY")


def ask_question(token: str, conversation_id: str, content: str) -> tuple[dict, int]:
    for attempt in range(4):
        started = time.monotonic()
        response = requests.post(
            f"{BASE_URL}/conversations/{conversation_id}/questions",
            headers={"Authorization": f"Bearer {token}"},
            json={"content": content},
            timeout=600,
        )
        elapsed_ms = int((time.monotonic() - started) * 1000)
        if response.status_code == 429 and attempt < 3:
            time.sleep(20)
            continue
        if response.status_code != 200:
            raise AssertionError(f"提问失败：{response.status_code} {response.text}")
        return response.json(), elapsed_ms
    raise AssertionError("提问持续被限流")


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


def evaluate_question(
    question: dict,
    answer: dict,
    elapsed_ms: int,
    course_documents: dict[str, str],
    document_texts: dict[str, str],
) -> dict:
    assistant = answer["assistantMessage"]
    citations = assistant["citations"]
    expected = question["expectedEvidence"]
    cited_documents = {citation["documentName"] for citation in citations}
    checks = {
        "outcomeMatches": assistant["refusal"] == (question["expectedOutcome"] == "REFUSAL"),
        "citationCount": len(citations),
        "citationsInCourse": cited_documents <= set(course_documents),
        "excerptsMatchDocuments": all(
            normalize(citation["excerpt"]) in normalize(document_texts[citation["documentName"]])
            for citation in citations
            if citation["documentName"] in document_texts
        ),
        "expectedDocumentCited": bool(expected) and expected["document"] in cited_documents,
        "keyPhrasesInAnswer": bool(expected)
        and all(phrase in assistant["content"] for phrase in expected["keyPhrases"]),
    }
    return {
        "id": question["id"],
        "category": question["category"],
        "course": question["course"],
        "question": question["question"],
        "expectedOutcome": question["expectedOutcome"],
        "expectedEvidence": expected,
        "answer": assistant["content"],
        "refusal": assistant["refusal"],
        "model": assistant["model"],
        "citations": citations,
        "latencyMs": elapsed_ms,
        "checks": checks,
        "failureReason": None,
        "manual": None,
    }


def summarize(records: list[dict]) -> dict:
    def check(record: dict, name: str) -> bool:
        return bool(record.get("checks", {}).get(name))

    direct = [record for record in records if record["category"] == "DIRECT"]
    insufficient = [record for record in records if record["category"] == "INSUFFICIENT"]
    answered = [record for record in records if not record["refusal"] and record["answer"]]
    latencies = sorted(record["latencyMs"] for record in records if record["latencyMs"])
    manual_direct = [record for record in direct if record.get("manual")]
    passed_direct = [record for record in manual_direct if record["manual"]["verdict"] == "PASS"]
    return {
        "questionCount": len(records),
        "directCount": len(direct),
        "followUpCount": len([r for r in records if r["category"] == "FOLLOW_UP"]),
        "insufficientCount": len(insufficient),
        "citationBoundaryCount": len([r for r in records if r["category"] == "CITATION_BOUNDARY"]),
        "refusalRateForInsufficient": (
            sum(1 for record in insufficient if record["refusal"]) / len(insufficient)
            if insufficient
            else 0.0
        ),
        "citationsValid": all(
            check(record, "citationsInCourse") and check(record, "excerptsMatchDocuments")
            for record in answered
        ),
        "manualDirectReviewed": len(manual_direct),
        "manualDirectCorrect": len(passed_direct),
        "manualDirectAccuracy": (
            len(passed_direct) / len(manual_direct) if manual_direct else None
        ),
        "latencyMs": {
            "median": latencies[len(latencies) // 2] if latencies else 0,
            "max": latencies[-1] if latencies else 0,
            "mean": int(sum(latencies) / len(latencies)) if latencies else 0,
        },
        "failureCount": len([record for record in records if record["failureReason"]]),
    }


def run() -> None:
    if not TEACHER_PASSWORD or not STUDENT_PASSWORD:
        raise SystemExit("必须设置 EVAL_TEACHER_PASSWORD 和 EVAL_STUDENT_PASSWORD")
    assert requests.get(f"{RAG_URL}/internal/health", timeout=10).status_code == 200

    dataset = json.loads(QUESTIONS.read_text(encoding="utf-8"))
    teacher_token = login(TEACHER_USERNAME, TEACHER_PASSWORD)
    student_token = login(STUDENT_USERNAME, STUDENT_PASSWORD)

    course_ids: dict[str, str] = {}
    course_documents: dict[str, dict[str, str]] = {}
    document_texts: dict[str, str] = {}
    document_ids: list[str] = []
    records: list[dict] = []
    conversations: dict[str, str] = {}
    try:
        for course in dataset["courses"]:
            created = create_course(
                teacher_token, f"M6 评测 {course['name']} {uuid.uuid4().hex[:6]}"
            )
            course_ids[course["key"]] = created["id"]
            course_documents[course["key"]] = {}
            for file_name in course["documents"]:
                path = DOCUMENTS / file_name
                document_texts[file_name] = document_text(path)
                uploaded = upload_document(teacher_token, created["id"], path)
                document_ids.append(uploaded["id"])
                ready = wait_until_ready(teacher_token, created["id"], uploaded["id"])
                course_documents[course["key"]][file_name] = ready["id"]
                print(f"READY {course['name']} {file_name} chunks={ready['chunkCount']}")

        for question in dataset["questions"]:
            course_id = course_ids[question["course"]]
            parent = question.get("followUpOf")
            if parent:
                conversation_id = conversations[parent]
            else:
                conversation_id = request(
                    "POST", "/conversations", student_token, 201, json={"courseId": course_id}
                ).json()["id"]
            conversations[question["id"]] = conversation_id
            try:
                answer, elapsed_ms = ask_question(student_token, conversation_id, question["question"])
                record = evaluate_question(
                    question, answer, elapsed_ms, course_documents[question["course"]], document_texts
                )
            except AssertionError as error:
                record = {
                    "id": question["id"],
                    "category": question["category"],
                    "course": question["course"],
                    "question": question["question"],
                    "expectedOutcome": question["expectedOutcome"],
                    "expectedEvidence": question["expectedEvidence"],
                    "answer": None,
                    "refusal": False,
                    "model": None,
                    "citations": [],
                    "latencyMs": 0,
                    "checks": {},
                    "failureReason": str(error),
                    "manual": None,
                }
            records.append(record)
            print(f"{record['id']} {record['category']} refusal={record['refusal']} "
                  f"latency={record['latencyMs']}ms citations={len(record['citations'])}")
    finally:
        if CLEANUP:
            for document_id in document_ids:
                try:
                    request("DELETE", f"/documents/{document_id}", teacher_token, 204)
                except AssertionError as error:
                    print(f"清理资料失败：{error}")
            if course_ids:
                try:
                    remove_conversations(list(course_ids.values()))
                except psycopg.Error as error:
                    print(f"清理会话失败：{error}")
            for course_id in course_ids.values():
                try:
                    request("DELETE", f"/courses/{course_id}", teacher_token, 204)
                except AssertionError as error:
                    print(f"清理课程失败：{error}")

    RESULTS.mkdir(parents=True, exist_ok=True)
    output = RESULTS / f"evaluation-{datetime.now(timezone.utc).strftime('%Y%m%dT%H%M%SZ')}.json"
    payload = {
        "generatedAt": datetime.now(timezone.utc).isoformat(),
        "baseUrl": BASE_URL,
        "ragUrl": RAG_URL,
        "summary": summarize(records),
        "questions": records,
    }
    output.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(payload["summary"], ensure_ascii=False, indent=2))
    print(f"结果已保存：{output}")


def summarize_file(path: Path) -> None:
    payload = json.loads(path.read_text(encoding="utf-8"))
    payload["summary"] = summarize(payload["questions"])
    path.write_text(json.dumps(payload, ensure_ascii=False, indent=2), encoding="utf-8")
    print(json.dumps(payload["summary"], ensure_ascii=False, indent=2))


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["run", "summarize"])
    parser.add_argument("result", nargs="?", default="")
    arguments = parser.parse_args()
    if arguments.action == "run":
        run()
    else:
        if not arguments.result:
            raise SystemExit("summarize 需要指定结果文件")
        summarize_file(Path(arguments.result))


if __name__ == "__main__":
    main()
