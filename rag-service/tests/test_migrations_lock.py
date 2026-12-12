import contextlib
from types import SimpleNamespace

import psycopg
import pytest
from psycopg.pq import TransactionStatus

from app import migrations


class FakeResult:
    def __init__(self, rows: list[tuple]) -> None:
        self.rows = rows

    def fetchone(self):
        return self.rows[0] if self.rows else None

    def fetchall(self):
        return self.rows


class FakeConnection:
    def __init__(self, fail_on: str | None = None) -> None:
        self.statements: list[str] = []
        self.rollbacks = 0
        self.fail_on = fail_on
        self.status = TransactionStatus.IDLE

    def __enter__(self) -> "FakeConnection":
        return self

    def __exit__(self, *_exc_info) -> bool:
        return False

    @property
    def info(self) -> SimpleNamespace:
        return SimpleNamespace(transaction_status=self.status)

    def execute(self, sql: str, params=None) -> FakeResult:
        self.statements.append(sql)
        if self.fail_on and self.fail_on in sql:
            self.status = TransactionStatus.INERROR
            raise psycopg.Error("migration statement failed")
        return FakeResult([])

    def transaction(self):
        return contextlib.nullcontext()

    def rollback(self) -> None:
        self.rollbacks += 1
        self.status = TransactionStatus.IDLE


def connect_to(connection: FakeConnection):
    def _connect(_dsn: str) -> FakeConnection:
        return connection

    return _connect


def test_migrations_take_and_release_an_advisory_lock(monkeypatch: pytest.MonkeyPatch) -> None:
    connection = FakeConnection()
    monkeypatch.setattr(migrations.psycopg, "connect", connect_to(connection))

    applied = migrations.run_migrations("postgresql+psycopg://user@localhost/db")

    assert applied == ["V1__create_document_chunks.sql"]
    assert "pg_advisory_lock" in connection.statements[0]
    assert "pg_advisory_unlock" in connection.statements[-1]
    lock_index = next(
        index for index, sql in enumerate(connection.statements) if "pg_advisory_lock" in sql
    )
    schema_index = next(
        index for index, sql in enumerate(connection.statements) if "CREATE SCHEMA" in sql
    )
    assert lock_index < schema_index
    assert connection.rollbacks == 0


def test_advisory_lock_is_released_when_a_migration_fails(
    monkeypatch: pytest.MonkeyPatch,
) -> None:
    connection = FakeConnection(fail_on="CREATE TABLE IF NOT EXISTS rag.document_chunks")
    monkeypatch.setattr(migrations.psycopg, "connect", connect_to(connection))

    with pytest.raises(psycopg.Error):
        migrations.run_migrations("postgresql+psycopg://user@localhost/db")

    assert "pg_advisory_unlock" in connection.statements[-1]
    assert connection.rollbacks == 1


def test_already_applied_migrations_are_skipped(monkeypatch: pytest.MonkeyPatch) -> None:
    class AppliedConnection(FakeConnection):
        def execute(self, sql: str, params=None) -> FakeResult:
            self.statements.append(sql)
            if "SELECT checksum FROM rag.schema_migrations" in sql:
                return FakeResult([(migrations_checksum(),)])
            return FakeResult([])

    connection = AppliedConnection()
    monkeypatch.setattr(migrations.psycopg, "connect", connect_to(connection))

    applied = migrations.run_migrations("postgresql+psycopg://user@localhost/db")

    assert applied == []
    assert "pg_advisory_unlock" in connection.statements[-1]


def migrations_checksum() -> str:
    import hashlib

    path = migrations.MIGRATIONS_DIRECTORY / "V1__create_document_chunks.sql"
    return hashlib.sha256(path.read_text(encoding="utf-8").encode("utf-8")).hexdigest()
