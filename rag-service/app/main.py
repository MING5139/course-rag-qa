import logging
import secrets
import time
import uuid
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Annotated, Literal

from fastapi import Depends, FastAPI, Header, HTTPException, Request, Response, status
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field, field_validator
from pydantic.alias_generators import to_camel

from app.embeddings import create_embedding_provider
from app.errors import (
    IndexRequestInvalidError,
    ServiceError,
    StorageFileUnreadableError,
    StoragePathInvalidError,
)
from app.indexing import IndexingService, IndexJob
from app.logging_context import (
    REQUEST_ID_HEADER,
    configure_logging,
    request_id_var,
    resolve_request_id,
)
from app.qa import QaService, create_qa_service
from app.settings import get_settings
from app.vector_store import VectorIndexRepository, close_connection_pools

logger = logging.getLogger(__name__)


@asynccontextmanager
async def validate_settings_on_startup(_: FastAPI):
    configure_logging()
    settings = get_settings()
    # Fail fast when the configured embedding provider cannot be built.
    create_embedding_provider(settings)
    yield
    close_connection_pools()


app = FastAPI(
    title="Course RAG QA - RAG Service",
    version="0.3.0",
    description="Internal service for document parsing, vector indexing and grounded course QA.",
    lifespan=validate_settings_on_startup,
)


@app.middleware("http")
async def attach_request_id(request: Request, call_next):
    token = request_id_var.set(resolve_request_id(request.headers.get(REQUEST_ID_HEADER)))
    try:
        response = await call_next(request)
        response.headers[REQUEST_ID_HEADER] = request_id_var.get()
        return response
    finally:
        request_id_var.reset(token)


class ApiModel(BaseModel):
    model_config = ConfigDict(alias_generator=to_camel, populate_by_name=True)


class HealthResponse(BaseModel):
    status: str
    service: str
    version: str


class IndexRequest(ApiModel):
    course_id: uuid.UUID
    document_id: uuid.UUID
    storage_path: str
    original_name: str = Field(min_length=1, max_length=255)
    content_hash: str = Field(pattern=r"^[0-9a-f]{64}$")
    embedding_model: str = Field(min_length=1, max_length=255)
    processing_version: int = Field(default=0, ge=0)


class IndexResponse(ApiModel):
    document_id: uuid.UUID
    status: Literal["READY"]
    chunk_count: int
    embedding_model: str
    vector_dimension: int


class IndexStateResponse(ApiModel):
    document_id: uuid.UUID
    course_id: uuid.UUID
    processing_version: int
    embedding_model: str
    vector_dimension: int
    chunk_count: int
    stored_chunk_count: int


class IndexStateListResponse(ApiModel):
    states: list[IndexStateResponse]
    truncated: bool


class QaHistoryMessage(ApiModel):
    role: Literal["USER", "ASSISTANT"]
    content: str = Field(min_length=1, max_length=4000)

    @field_validator("content")
    @classmethod
    def strip_content(cls, value: str) -> str:
        stripped = value.strip()
        if not stripped:
            raise ValueError("内容不能为空")
        return stripped


class QaRequest(ApiModel):
    course_id: uuid.UUID
    question: str = Field(min_length=1, max_length=4000)
    history: list[QaHistoryMessage] = Field(default_factory=list, max_length=20)
    ready_document_ids: list[uuid.UUID] = Field(max_length=50)

    @field_validator("question")
    @classmethod
    def strip_question(cls, value: str) -> str:
        stripped = value.strip()
        if not stripped:
            raise ValueError("问题不能为空")
        return stripped


class CitationResponse(ApiModel):
    number: int = Field(ge=1)
    chunk_id: uuid.UUID
    document_id: uuid.UUID
    document_name: str
    location: str
    excerpt: str


class QaResponse(ApiModel):
    answer: str
    refusal: bool
    model: str | None
    citations: list[CitationResponse]


def require_internal_service_token(
    token: Annotated[str | None, Header(alias="X-Internal-Service-Token")] = None,
) -> None:
    expected = get_settings().rag_internal_service_token
    if not token or not secrets.compare_digest(token, expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid internal service token",
        )


def get_indexing_service() -> IndexingService:
    settings = get_settings()
    return IndexingService(settings, VectorIndexRepository(settings.rag_database_url))


def get_qa_service() -> QaService:
    return create_qa_service(get_settings())


def resolve_storage_path(raw_path: str) -> Path:
    path = Path(raw_path)
    if not path.is_absolute():
        raise StoragePathInvalidError("资料文件路径无效，请重新上传")
    resolved = path.resolve()
    allowed_root = get_settings().rag_storage_root.strip()
    if allowed_root and Path(allowed_root).resolve() not in resolved.parents:
        raise StoragePathInvalidError("资料文件路径超出允许范围")
    if not resolved.is_file():
        raise StorageFileUnreadableError("资料文件不可访问，请重新上传")
    return resolved


@app.exception_handler(ServiceError)
async def service_error_handler(_request: Request, exception: ServiceError) -> JSONResponse:
    if exception.status_code >= 500:
        logged_exception = exception.cause or exception
        logger.error(
            "RAG operation failed: code=%s stage=%s",
            exception.code,
            exception.stage,
            exc_info=(type(logged_exception), logged_exception, logged_exception.__traceback__),
        )
    elif exception.status_code >= 400:
        # Client-side failures are expected traffic; log only safe identifiers and the
        # safe Chinese message - never storage paths, document text, questions or secrets.
        logger.warning(
            "RAG request rejected: code=%s stage=%s message=%s",
            exception.code,
            exception.stage,
            exception.message,
        )
    return JSONResponse(
        status_code=exception.status_code,
        content={
            "code": exception.code,
            "message": exception.message,
            "stage": exception.stage,
            "retryable": exception.retryable,
        },
    )


@app.exception_handler(RequestValidationError)
async def validation_error_handler(
    _request: Request,
    _exception: RequestValidationError,
) -> JSONResponse:
    return JSONResponse(
        status_code=422,
        content={
            "code": "VALIDATION_ERROR",
            "message": "请求字段格式不正确",
            "stage": "VALIDATING",
            "retryable": False,
        },
    )


@app.get("/internal/health", response_model=HealthResponse, tags=["system"])
def health() -> HealthResponse:
    return HealthResponse(status="UP", service="course-rag-qa-rag-service", version=app.version)


@app.post(
    "/internal/documents/{document_id}/index",
    response_model=IndexResponse,
    dependencies=[Depends(require_internal_service_token)],
    tags=["document indexing"],
)
def index_document(
    document_id: uuid.UUID,
    request: IndexRequest,
    service: Annotated[IndexingService, Depends(get_indexing_service)],
) -> IndexResponse:
    if document_id != request.document_id:
        raise IndexRequestInvalidError("路径与请求中的资料 ID 不一致")
    storage_path = resolve_storage_path(request.storage_path)
    job = IndexJob(
        course_id=request.course_id,
        document_id=document_id,
        storage_path=storage_path,
        original_name=request.original_name,
        content_hash=request.content_hash,
        embedding_model=request.embedding_model,
        processing_version=request.processing_version,
    )
    started_at = time.monotonic()
    result = service.index(job)
    logger.info(
        "document index completed: course_id=%s document_id=%s processing_version=%s "
        "chunk_count=%s duration_ms=%d",
        request.course_id,
        document_id,
        request.processing_version,
        result.chunk_count,
        int((time.monotonic() - started_at) * 1000),
    )
    return IndexResponse(
        document_id=document_id,
        status="READY",
        chunk_count=result.chunk_count,
        embedding_model=result.embedding_model,
        vector_dimension=result.vector_dimension,
    )


@app.post(
    "/internal/qa",
    response_model=QaResponse,
    dependencies=[Depends(require_internal_service_token)],
    tags=["course QA"],
)
def answer_question(
    request: QaRequest,
    service: Annotated[QaService, Depends(get_qa_service)],
) -> QaResponse:
    started_at = time.monotonic()
    result = service.answer(
        request.course_id,
        request.question,
        [item.model_dump() for item in request.history],
        request.ready_document_ids,
    )
    logger.info(
        "course qa completed: course_id=%s ready_documents=%d refusal=%s "
        "citation_count=%d duration_ms=%d",
        request.course_id,
        len(request.ready_document_ids),
        result["refusal"],
        len(result["citations"]),
        int((time.monotonic() - started_at) * 1000),
    )
    return QaResponse(**result)


@app.delete(
    "/internal/documents/{document_id}/index",
    status_code=status.HTTP_204_NO_CONTENT,
    dependencies=[Depends(require_internal_service_token)],
    tags=["document indexing"],
)
def delete_document_index(
    document_id: uuid.UUID,
    service: Annotated[IndexingService, Depends(get_indexing_service)],
) -> Response:
    deleted = service.store.delete(document_id)
    logger.info("document index deleted: document_id=%s deleted_chunks=%d", document_id, deleted)
    return Response(status_code=status.HTTP_204_NO_CONTENT)


@app.get(
    "/internal/documents/index-state",
    response_model=IndexStateListResponse,
    dependencies=[Depends(require_internal_service_token)],
    tags=["document indexing"],
)
def list_index_states(
    service: Annotated[IndexingService, Depends(get_indexing_service)],
) -> IndexStateListResponse:
    limit = get_settings().index_state_max_documents
    states = service.store.list_index_states(limit)
    truncated = len(states) >= limit
    logger.info("index state listed: state_count=%d truncated=%s", len(states), truncated)
    return IndexStateListResponse(states=states, truncated=truncated)
