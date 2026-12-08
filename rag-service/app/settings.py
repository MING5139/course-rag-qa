from functools import lru_cache

from pydantic import Field
from pydantic_settings import BaseSettings, SettingsConfigDict


class Settings(BaseSettings):
    model_config = SettingsConfigDict(
        env_file=".env",
        env_file_encoding="utf-8",
        extra="ignore",
    )

    rag_database_url: str = (
        "postgresql+psycopg://course_rag:course_rag_local@127.0.0.1:5432/"
        "course_rag_qa?options=-csearch_path%3Drag"
    )
    rag_embedding_provider: str = "hashing"
    embedding_api_base: str = ""
    embedding_api_key: str = ""
    embedding_model: str = "hashing-local-v1"
    embedding_dimension: int = Field(default=64, ge=1, le=4096)
    embedding_timeout_seconds: float = Field(default=30, gt=0, le=300)
    embedding_max_attempts: int = Field(default=3, ge=1, le=5)
    chunk_size_chars: int = Field(default=600, ge=100, le=2000)
    chunk_overlap_chars: int = Field(default=100, ge=0, le=500)
    chunk_min_chars: int = Field(default=20, ge=1, le=500)


@lru_cache
def get_settings() -> Settings:
    return Settings()
