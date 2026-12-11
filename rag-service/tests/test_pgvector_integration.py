import shutil
import subprocess
import time
import uuid
from pathlib import Path

import psycopg
import pytest

from app.documents import DocumentChunk, SourceLocation
from app.errors import ModelConflictError, ServiceError
from app.indexing import IndexJob
from app.migrations import run_migrations
from app.vector_store import VectorIndexRepository


def docker_command() -> str:
    command = shutil.which("docker")
    if not command:
        pytest.skip("Docker CLI is required for pgvector integration tests")
    return command


@pytest.fixture(scope="module")
def database_url():
    docker = docker_command()
    name = f"course-rag-m3-test-{uuid.uuid4().hex[:12]}"
    subprocess.run(
        [
            docker, "run", "-d", "--name", name,
            "-e", "POSTGRES_USER=rag_test",
            "-e", "POSTGRES_PASSWORD=rag_test",
            "-e", "POSTGRES_DB=rag_test",
            "-p", "127.0.0.1::5432",
            "pgvector/pgvector:pg16",
        ],
        check=True,
        capture_output=True,
        text=True,
    )
    try:
        port_output = subprocess.run(
            [docker, "port", name, "5432/tcp"], check=True, capture_output=True, text=True
        ).stdout.strip()
        port = port_output.rsplit(":", 1)[1]
        url = (
            f"postgresql+psycopg://rag_test:rag_test@127.0.0.1:{port}/rag_test"
            "?options=-csearch_path%3Drag"
        )
        for attempt in range(30):
            try:
                with psycopg.connect(url.replace("postgresql+psycopg://", "postgresql://")):
                    break
            except psycopg.OperationalError:
                if attempt == 29:
                    raise
                time.sleep(1)
        yield url
    finally:
        subprocess.run([docker, "rm", "-f", name], check=True, capture_output=True)


@pytest.fixture
def repository(database_url: str) -> VectorIndexRepository:
    run_migrations(database_url)
    return VectorIndexRepository(database_url)


def job(
    document_id: uuid.UUID,
    course_id: uuid.UUID,
    version: int = 0,
    content: str = "a",
) -> IndexJob:
    return IndexJob(
        course_id=course_id,
        document_id=document_id,
        storage_path=Path("unused.pdf"),
        original_name="chapter.pdf",
        content_hash=content * 64,
        embedding_model="test-model-v1",
        processing_version=version,
    )


def chunk(index: int, content: str) -> DocumentChunk:
    return DocumentChunk(
        content=content,
        original_text=content,
        location=SourceLocation("PDF_PAGE", page_number=1),
        chunk_index=index,
    )


def test_migration_is_repeatable_and_creates_real_vector_column(database_url: str) -> None:
    first = run_migrations(database_url)
    second = run_migrations(database_url)

    assert first == ["V1__create_document_chunks.sql"]
    assert second == []
    dsn = database_url.replace("postgresql+psycopg://", "postgresql://")
    with psycopg.connect(dsn) as connection:
        assert connection.execute("SELECT vector_dims('[1,2,3]'::vector)").fetchone()[0] == 3
        assert connection.execute(
            "SELECT count(*) FROM rag.document_chunks"
        ).fetchone()[0] == 0


def test_vector_replace_is_idempotent_versioned_and_delete_removes_results(
    repository: VectorIndexRepository,
) -> None:
    course_id = uuid.uuid4()
    document_id = uuid.uuid4()
    original_job = job(document_id, course_id)
    original_chunks = [chunk(0, "Processes manage execution."), chunk(1, "Files store data.")]

    result = repository.replace(original_job, "test-model-v1", 4, original_chunks, [
        [1.0, 0.0, 0.0, 0.0], [0.0, 1.0, 0.0, 0.0],
    ])

    assert result.chunk_count == 2
    assert repository.count_chunks(document_id) == 2
    assert repository.find_idempotent(original_job, "test-model-v1", 4).idempotent_replay
    first_match = repository.search(
        course_id, [1.0, 0.0, 0.0, 0.0], "test-model-v1", 4, [document_id]
    )[0]
    assert first_match["originalText"] == "Processes manage execution."
    assert first_match["documentName"] == "chapter.pdf"
    assert first_match["distance"] == 0

    with pytest.raises(ModelConflictError):
        repository.find_idempotent(job(document_id, course_id, content="b"), "test-model-v1", 4)
    assert repository.count_chunks(document_id) == 2

    rebuilt = repository.replace(
        job(document_id, course_id, version=1, content="b"),
        "test-model-v1",
        4,
        [chunk(0, "Threads share process resources.")],
        [[0.0, 0.0, 1.0, 0.0]],
    )
    assert rebuilt.chunk_count == 1
    assert repository.count_chunks(document_id) == 1
    assert "Threads" in repository.fetch_chunks(document_id)[0]["content"]

    assert repository.delete(document_id) == 1
    assert repository.delete(document_id) == 0
    assert repository.search(
        course_id, [1.0, 0.0, 0.0, 0.0], "test-model-v1", 4, [document_id]
    ) == []


def test_index_states_report_recorded_and_stored_chunk_counts(
    repository: VectorIndexRepository,
) -> None:
    course_id = uuid.uuid4()
    document_id = uuid.uuid4()
    repository.replace(
        job(document_id, course_id),
        "test-model-v1",
        4,
        [chunk(0, "Processes manage execution."), chunk(1, "Files store data.")],
        [[1.0, 0.0, 0.0, 0.0], [0.0, 1.0, 0.0, 0.0]],
    )

    states = {state["documentId"]: state for state in repository.list_index_states(100)}

    assert states[str(document_id)] == {
        "documentId": str(document_id),
        "courseId": str(course_id),
        "processingVersion": 0,
        "embeddingModel": "test-model-v1",
        "vectorDimension": 4,
        "chunkCount": 2,
        "storedChunkCount": 2,
    }

    assert repository.delete(document_id) == 2
    remaining = {state["documentId"] for state in repository.list_index_states(100)}
    assert str(document_id) not in remaining


def test_course_model_conflict_and_failed_replace_preserve_existing_index(
    repository: VectorIndexRepository,
) -> None:
    course_id = uuid.uuid4()
    first_document = uuid.uuid4()
    repository.replace(
        job(first_document, course_id), "test-model-v1", 4,
        [chunk(0, "Original index remains available.")], [[1.0, 0.0, 0.0, 0.0]],
    )

    with pytest.raises(ModelConflictError, match="完整重建"):
        repository.replace(
            job(uuid.uuid4(), course_id), "another-model", 8,
            [chunk(0, "Incompatible vector.")], [[1.0] * 8],
        )

    with pytest.raises(ServiceError) as error:
        repository.replace(
            job(first_document, course_id, version=1, content="b"),
            "test-model-v1",
            4,
            [chunk(0, "first replacement"), chunk(0, "duplicate index")],
            [[1.0, 0.0, 0.0, 0.0], [0.0, 1.0, 0.0, 0.0]],
        )

    assert error.value.status_code == 503
    assert repository.count_chunks(first_document) == 1
    persisted = repository.fetch_chunks(first_document)
    assert persisted[0]["content"] == "Original index remains available."
    query = [1.0, 0.0, 0.0, 0.0]
    assert repository.search(course_id, query, "test-model-v1", 4, []) == []
    assert repository.search(course_id, query, "test-model-v1", 4, [uuid.uuid4()]) == []
    assert repository.search(course_id, query, "test-model-v1", 4, [first_document])[0][
        "documentId"
    ] == str(first_document)
