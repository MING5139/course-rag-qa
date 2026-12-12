"""Create or drop the dedicated database used by the Playwright end-to-end suite.

The suite never touches the development database: every run recreates
``course_rag_qa_e2e`` so the browser flow starts from an empty, migrated schema.
Run with the RAG service virtual environment, which already provides psycopg.
"""

import argparse
import os
import re

import psycopg

DEFAULT_DATABASE = "course_rag_qa_e2e"
IDENTIFIER_PATTERN = re.compile(r"^[A-Za-z0-9_]+$")
REQUIRED_SUFFIX = "_e2e"


def admin_dsn() -> str:
    host = os.environ.get("E2E_DB_HOST", "127.0.0.1")
    port = os.environ.get("E2E_DB_PORT", "5432")
    user = os.environ.get("E2E_DB_USER", "course_rag")
    password = os.environ.get("E2E_DB_PASSWORD", "course_rag_local")
    return f"postgresql://{user}:{password}@{host}:{port}/postgres"


def target_database() -> str:
    name = os.environ.get("E2E_DB_NAME", DEFAULT_DATABASE)
    if not IDENTIFIER_PATTERN.fullmatch(name):
        raise SystemExit(f"非法的数据库名：{name}")
    if not name.endswith(REQUIRED_SUFFIX):
        raise SystemExit(
            f"拒绝操作数据库 {name}：E2E_DB_NAME 必须以 {REQUIRED_SUFFIX} 结尾，避免误删开发库"
        )
    return name


def main() -> None:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("action", choices=["prepare", "drop"])
    arguments = parser.parse_args()

    name = target_database()
    with psycopg.connect(admin_dsn(), autocommit=True) as connection:
        connection.execute(
            "SELECT pg_terminate_backend(pid) FROM pg_stat_activity "
            "WHERE datname = %s AND pid <> pg_backend_pid()",
            (name,),
        )
        connection.execute(f'DROP DATABASE IF EXISTS "{name}"')
        if arguments.action == "prepare":
            connection.execute(f'CREATE DATABASE "{name}"')
    print(f"e2e database {arguments.action} completed: {name}")


if __name__ == "__main__":
    main()
