from functools import lru_cache

from pydantic import Field, model_validator
from pydantic_settings import BaseSettings, SettingsConfigDict

DEFAULT_INTERNAL_SERVICE_TOKEN = "local-rag-internal-token-change-me"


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
    rag_internal_service_token: str = DEFAULT_INTERNAL_SERVICE_TOKEN
    rag_env: str = "local"
    embedding_api_base: str = ""
    embedding_api_key: str = ""
    embedding_model: str = "hashing-local-v1"
    embedding_dimension: int = Field(default=64, ge=1, le=4096)
    embedding_timeout_seconds: float = Field(default=30, gt=0, le=300)
    embedding_max_attempts: int = Field(default=3, ge=1, le=5)
    embedding_batch_size: int = Field(default=16, ge=1, le=64)
    embedding_retry_backoff_seconds: float = Field(default=0.5, ge=0, le=10)
    chunk_size_chars: int = Field(default=600, ge=100, le=2000)
    chunk_overlap_chars: int = Field(default=100, ge=0, le=500)
    chunk_min_chars: int = Field(default=20, ge=1, le=500)

    @model_validator(mode="after")
    def validate_internal_service_token(self) -> "Settings":
        if (
            self.rag_env.lower() not in {"local", "test"}
            and (
                not self.rag_internal_service_token.strip()
                or self.rag_internal_service_token == DEFAULT_INTERNAL_SERVICE_TOKEN
            )
        ):
            raise ValueError("非 local/test 环境必须设置独立且非默认的 RAG_INTERNAL_SERVICE_TOKEN")
        return self


@lru_cache
def get_settings() -> Settings:
    return Settings()
