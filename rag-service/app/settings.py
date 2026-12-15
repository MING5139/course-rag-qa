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
    rag_storage_root: str = ""
    # Empty by default: only an explicit local/test RAG_ENV may use the documented default token.
    rag_env: str = ""
    embedding_api_base: str = ""
    embedding_api_key: str = ""
    embedding_model: str = "hashing-local-v1"
    embedding_dimension: int = Field(default=64, ge=1, le=4096)
    embedding_timeout_seconds: float = Field(default=30, gt=0, le=300)
    embedding_max_attempts: int = Field(default=3, ge=1, le=5)
    embedding_batch_size: int = Field(default=16, ge=1, le=64)
    embedding_retry_backoff_seconds: float = Field(default=0.5, ge=0, le=10)
    llm_api_base: str = ""
    llm_api_key: str = ""
    llm_model: str = "glm-5.4"
    llm_timeout_seconds: float = Field(default=60, gt=0, le=300)
    llm_max_attempts: int = Field(default=3, ge=1, le=5)
    llm_retry_backoff_seconds: float = Field(default=0.5, ge=0, le=10)
    qa_top_k: int = Field(default=6, ge=1, le=20)
    qa_min_similarity: float = Field(default=0.35, ge=-1, le=1)
    qa_max_context_chars: int = Field(default=6000, ge=500, le=50000)
    qa_history_messages: int = Field(default=8, ge=0, le=20)
    chunk_size_chars: int = Field(default=600, ge=100, le=2000)
    chunk_overlap_chars: int = Field(default=100, ge=0, le=500)
    chunk_min_chars: int = Field(default=20, ge=1, le=500)
    index_state_max_documents: int = Field(default=1000, ge=1, le=10000)
    office_converter_path: str = ""
    office_conversion_timeout_seconds: float = Field(default=60, gt=0, le=600)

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
