from pathlib import Path

SERVICE_ROOT = Path(__file__).resolve().parent.parent


def test_requirements_do_not_declare_the_unused_langchain_dependency() -> None:
    requirements = (SERVICE_ROOT / "requirements.txt").read_text(encoding="utf-8")

    assert "langchain" not in requirements
    assert "psycopg-pool" in requirements


def test_no_application_module_imports_langchain() -> None:
    offenders = [
        path.name
        for path in (SERVICE_ROOT / "app").glob("*.py")
        if "langchain" in path.read_text(encoding="utf-8")
    ]

    assert offenders == []


def test_env_example_sets_an_explicit_environment_and_ends_with_a_newline() -> None:
    env_example = (SERVICE_ROOT / ".env.example").read_text(encoding="utf-8")

    assert "RAG_ENV=local" in env_example
    assert env_example.endswith("\n")
