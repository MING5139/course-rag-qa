import uuid
from contextlib import contextmanager

import pytest
from psycopg_pool import PoolTimeout

from app import vector_store
from app.errors import ServiceError
from app.vector_store import (
    VectorIndexRepository,
    close_connection_pools,
    get_connection_pool,
)


class FakeResult:
    def __init__(self, rows: list[tuple]) -> None:
        self.rows = rows

    def fetchone(self):
        return self.rows[0] if self.rows else None

    def fetchall(self):
        return self.rows


class RecordingConnection:
    def __init__(self, rows: list[tuple]) -> None:
        self.rows = rows
        self.statements: list[str] = []

    def execute(self, sql: str, params=None) -> FakeResult:
        self.statements.append(sql)
        return FakeResult(self.rows)


class FakePool:
    def __init__(self, rows: list[tuple] | None = None) -> None:
        self.connection_instance = RecordingConnection(rows or [(7,)])
        self.acquired = 0
        self.closed = False

    @contextmanager
    def connection(self):
        self.acquired += 1
        yield self.connection_instance

    def close(self) -> None:
        self.closed = True


@pytest.fixture(autouse=True)
def clean_pools():
    close_connection_pools()
    yield
    close_connection_pools()


def test_one_pool_is_reused_per_database_url(monkeypatch: pytest.MonkeyPatch) -> None:
    created = []

    class RecordingPool(FakePool):
        def __init__(self, dsn: str, **kwargs) -> None:
            super().__init__()
            created.append((dsn, kwargs))

    monkeypatch.setattr(vector_store, "ConnectionPool", RecordingPool)
    url = "postgresql+psycopg://user@localhost:5432/db?options=-csearch_path%3Drag"

    first = get_connection_pool(url)
    second = get_connection_pool(url)
    other = get_connection_pool("postgresql+psycopg://user@localhost:5433/other")

    assert first is second
    assert other is not first
    assert len(created) == 2
    assert created[0][0] == "postgresql://user@localhost:5432/db?options=-csearch_path%3Drag"
    assert created[0][1]["min_size"] >= 1
    assert created[0][1]["max_size"] >= created[0][1]["min_size"]

    close_connection_pools()
    assert first.closed is True
    assert other.closed is True


def test_repository_operations_use_an_injected_pool() -> None:
    pool = FakePool()
    repository = VectorIndexRepository("postgresql+psycopg://user@localhost/db", pool=pool)

    assert repository.count_chunks(uuid.uuid4()) == 7
    assert pool.acquired == 1
    assert "count(*)" in pool.connection_instance.statements[0]


class ExhaustedPool:
    @contextmanager
    def connection(self):
        raise PoolTimeout("couldn't get a connection after 5.00 sec")
        yield  # pragma: no cover


def test_repository_falls_back_to_the_shared_pool(monkeypatch: pytest.MonkeyPatch) -> None:
    pool = FakePool()
    monkeypatch.setattr(vector_store, "get_connection_pool", lambda _url: pool)
    repository = VectorIndexRepository("postgresql+psycopg://user@localhost/db")

    assert repository.count_chunks(uuid.uuid4()) == 7
    assert pool.acquired == 1


def test_pool_exhaustion_is_reported_as_a_retryable_storage_error() -> None:
    pool = ExhaustedPool()
    repository = VectorIndexRepository("postgresql+psycopg://user@localhost/db", pool=pool)

    with pytest.raises(ServiceError) as index_error:
        repository.list_index_states(10)
    with pytest.raises(ServiceError) as search_error:
        repository.search(uuid.uuid4(), [0.1], "model", 1, [uuid.uuid4()])

    assert index_error.value.status_code == 503
    assert index_error.value.code == "INDEX_STORAGE_ERROR"
    assert search_error.value.status_code == 503
    assert search_error.value.code == "RETRIEVAL_STORAGE_ERROR"
    assert search_error.value.retryable is True
