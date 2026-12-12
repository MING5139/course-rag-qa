import logging
import uuid

import pytest

from app.errors import LlmUpstreamError
from app.qa import REFUSAL_ANSWER, REFUSAL_MARKER, QaService
from app.settings import Settings


class FakeEmbedding:
    model = "test-embedding"
    dimension = 3

    def __init__(self) -> None:
        self.inputs = []

    def embed(self, texts: list[str]) -> list[list[float]]:
        self.inputs.append(texts)
        return [[0.1, 0.2, 0.3] for _ in texts]


class FakeStore:
    def __init__(self, matches=None) -> None:
        self.matches = matches or []
        self.calls = []

    def search(self, *args):
        self.calls.append(args)
        return self.matches


class FakeChat:
    def __init__(self, responses: list[str], rewrite_error: Exception | None = None) -> None:
        self.responses = list(responses)
        self.calls = []
        self.rewrite_error = rewrite_error

    def complete(self, messages, **kwargs) -> str:
        self.calls.append({"messages": messages, **kwargs})
        if kwargs.get("stage") == "REWRITING" and self.rewrite_error is not None:
            raise self.rewrite_error
        return self.responses.pop(0)


def match(content: str = "进程是资源分配的基本单位。", distance: float = 0.1) -> dict:
    return {
        "chunkId": str(uuid.uuid4()),
        "documentId": str(uuid.uuid4()),
        "documentName": "chapter.pdf",
        "originalText": content,
        "sourceLocation": {"sourceType": "PDF", "pageNumber": 2},
        "distance": distance,
    }


def build_service(matches=None, responses=None, rewrite_error: Exception | None = None):
    settings = Settings(qa_min_similarity=0.35)
    embedding = FakeEmbedding()
    store = FakeStore(matches)
    chat = FakeChat(responses or [], rewrite_error)
    return QaService(settings, store, embedding, chat), embedding, store, chat


def test_empty_ready_whitelist_refuses_without_embedding_or_model_call() -> None:
    service, embedding, store, chat = build_service(responses=["should not run"])

    result = service.answer(uuid.uuid4(), "什么是进程？", [], [])

    assert result == {
        "answer": REFUSAL_ANSWER, "refusal": True, "model": None, "citations": []
    }
    assert embedding.inputs == []
    assert store.calls == []
    assert chat.calls == []


def test_grounded_answer_uses_real_evidence_and_system_citations() -> None:
    evidence = match()
    service, embedding, store, chat = build_service([evidence], ["进程是资源分配单位 [1]"])
    course_id = uuid.uuid4()
    document_id = uuid.uuid4()

    result = service.answer(course_id, "什么是进程？", [], [document_id])

    assert result["refusal"] is False
    assert result["model"] == "glm-5.4"
    assert result["citations"] == [{
        "number": 1,
        "chunkId": evidence["chunkId"],
        "documentId": evidence["documentId"],
        "documentName": "chapter.pdf",
        "location": "第 2 页",
        "excerpt": evidence["originalText"],
    }]
    assert embedding.inputs == [["什么是进程？"]]
    assert store.calls[0][0] == course_id
    assert store.calls[0][4] == [document_id]
    assert len(chat.calls) == 1


def test_low_similarity_results_refuse_before_generation() -> None:
    service, _embedding, _store, chat = build_service([match(distance=0.8)])

    result = service.answer(uuid.uuid4(), "无关问题", [], [uuid.uuid4()])

    assert result["refusal"] is True
    assert result["model"] is None
    assert result["citations"] == []
    assert chat.calls == []


def test_follow_up_rewrite_only_uses_supplied_history_before_retrieval() -> None:
    service, embedding, _store, chat = build_service(
        [match()], ["进程和线程有什么区别？", "进程是资源分配单位 [1]"]
    )
    history = [{"role": "USER", "content": "什么是进程？"}]

    result = service.answer(uuid.uuid4(), "它和线程有什么区别？", history, [uuid.uuid4()])

    assert embedding.inputs == [["进程和线程有什么区别？"]]
    assert chat.calls[0]["stage"] == "REWRITING"
    assert chat.calls[0]["messages"][1]["content"].startswith("{")
    assert "什么是进程" in chat.calls[0]["messages"][1]["content"]
    assert result["refusal"] is False


@pytest.mark.parametrize("rewrite_error", [
    LlmUpstreamError("大模型服务暂时不可用", 502, stage="REWRITING"),
    RuntimeError("unexpected client failure"),
])
def test_failed_rewrite_falls_back_to_the_original_question(
    caplog, rewrite_error: Exception
) -> None:
    service, embedding, _store, chat = build_service(
        [match()], ["进程是资源分配单位 [1]"], rewrite_error=rewrite_error
    )
    history = [{"role": "USER", "content": "历史里不应该出现在日志中的内容"}]

    with caplog.at_level(logging.WARNING, logger="app.qa"):
        result = service.answer(uuid.uuid4(), "它和线程有什么区别？", history, [uuid.uuid4()])

    assert embedding.inputs == [["它和线程有什么区别？"]]
    assert result["refusal"] is False
    assert len(chat.calls) == 2
    assert "REWRITING" in caplog.text
    assert "它和线程有什么区别？" not in caplog.text
    assert "历史里不应该出现在日志中的内容" not in caplog.text


def test_rewrite_failure_logs_only_the_error_code(caplog) -> None:
    service, _embedding, _store, _chat = build_service(
        [match()], ["进程是资源分配单位 [1]"],
        rewrite_error=LlmUpstreamError("大模型服务暂时不可用", 502, stage="REWRITING"),
    )

    with caplog.at_level(logging.WARNING, logger="app.qa"):
        service.answer(
            uuid.uuid4(), "追问？", [{"role": "USER", "content": "上文"}], [uuid.uuid4()]
        )

    assert "LLM_UPSTREAM_ERROR" in caplog.text
    assert "大模型服务暂时不可用" not in caplog.text


def test_invalid_citation_is_corrected_once() -> None:
    service, _embedding, _store, chat = build_service(
        [match()], ["无依据回答 [99]", "正确答案 [1]"]
    )

    result = service.answer(uuid.uuid4(), "什么是进程？", [], [uuid.uuid4()])

    assert result["answer"] == "正确答案 [1]"
    assert result["citations"][0]["number"] == 1
    assert len(chat.calls) == 2


def test_persistent_invalid_citation_degrades_to_refusal() -> None:
    service, _embedding, _store, chat = build_service(
        [match()], ["第一次 [8]", "第二次 [9]"]
    )

    result = service.answer(uuid.uuid4(), "什么是进程？", [], [uuid.uuid4()])

    assert result["refusal"] is True
    assert result["model"] is None
    assert result["citations"] == []
    assert len(chat.calls) == 2


def test_answer_system_prompt_requires_plain_text_and_keeps_marker_rules() -> None:
    service, _embedding, _store, chat = build_service([match()], ["答案 [1]"])

    service.answer(uuid.uuid4(), "什么是进程？", [], [uuid.uuid4()])

    prompt = chat.calls[0]["messages"][0]["content"]
    assert "纯文本" in prompt
    assert "Markdown" in prompt
    assert REFUSAL_MARKER in prompt
    assert "[1]" in prompt
