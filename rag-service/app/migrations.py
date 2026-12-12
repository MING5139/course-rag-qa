import hashlib
import re
from pathlib import Path

import psycopg
from psycopg.pq import TransactionStatus

from app.settings import get_settings

MIGRATIONS_DIRECTORY = Path(__file__).resolve().parent.parent / "migrations"
MIGRATION_PATTERN = re.compile(r"^V(\d+)__.+\.sql$")
# Fixed key so every worker of every deployment serialises on the same advisory lock.
MIGRATION_ADVISORY_LOCK_KEY = "course-rag-qa:schema-migrations"


def psycopg_dsn(database_url: str) -> str:
    return database_url.replace("postgresql+psycopg://", "postgresql://", 1)


def run_migrations(database_url: str) -> list[str]:
    applied_now = []
    with psycopg.connect(psycopg_dsn(database_url)) as connection:
        connection.execute(
            "SELECT pg_advisory_lock(hashtext(%s))", (MIGRATION_ADVISORY_LOCK_KEY,)
        )
        try:
            applied_now = _apply_migrations(connection)
        finally:
            if connection.info.transaction_status == TransactionStatus.INERROR:
                # A failed statement leaves the transaction aborted; unlock needs a clean one.
                connection.rollback()
            connection.execute(
                "SELECT pg_advisory_unlock(hashtext(%s))", (MIGRATION_ADVISORY_LOCK_KEY,)
            )
    return applied_now


def _apply_migrations(connection: psycopg.Connection) -> list[str]:
    applied_now = []
    connection.execute("CREATE SCHEMA IF NOT EXISTS rag")
    connection.execute(
        """
        CREATE TABLE IF NOT EXISTS rag.schema_migrations (
            version BIGINT PRIMARY KEY,
            checksum VARCHAR(64) NOT NULL,
            applied_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
        )
        """
    )
    for path in sorted(MIGRATIONS_DIRECTORY.glob("V*__*.sql")):
        match = MIGRATION_PATTERN.match(path.name)
        if not match:
            continue
        version = int(match.group(1))
        sql = path.read_text(encoding="utf-8")
        checksum = hashlib.sha256(sql.encode("utf-8")).hexdigest()
        row = connection.execute(
            "SELECT checksum FROM rag.schema_migrations WHERE version = %s", (version,)
        ).fetchone()
        if row:
            if row[0] != checksum:
                raise RuntimeError(f"已应用迁移 {path.name} 的校验和不一致")
            continue
        with connection.transaction():
            connection.execute(sql)
            connection.execute(
                "INSERT INTO rag.schema_migrations (version, checksum) VALUES (%s, %s)",
                (version, checksum),
            )
        applied_now.append(path.name)
    return applied_now


def main() -> None:
    applied = run_migrations(get_settings().rag_database_url)
    print("Applied migrations: " + (", ".join(applied) if applied else "none"))


if __name__ == "__main__":
    main()
