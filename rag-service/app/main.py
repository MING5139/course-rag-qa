import logging
import secrets
import uuid
from contextlib import asynccontextmanager
from pathlib import Path
from typing import Annotated, Literal

from fastapi import Depends, FastAPI, Header, HTTPException, Request, Response, status
from fastapi.exceptions import RequestValidationError
from fastapi.responses import JSONResponse
from pydantic import BaseModel, ConfigDict, Field
from pydantic.alias_generators import to_camel

from app.errors import DocumentContentError, ServiceError
from app.indexing import IndexingService, IndexJob
from app.settings import get_settings
from app.vector_store import VectorIndexRepository

logger = logging.getLogger(__name__)


@asynccontextmanager
async def validate_settings_on_startup(_: FastAPI):
    get_settings()
    yield


app = FastAPI(
    title="Course RAG QA - RAG Service",
    version="0.3.0",
    description="Internal service for document parsing, vector indexing and grounded course QA.",
    lifespan=validate_settings_on_startup,
)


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
        raise DocumentContentError("路径与请求中的资料 ID 不一致")
    storage_path = Path(request.storage_path)
    if not storage_path.is_file():
        raise DocumentContentError("资料文件不可访问，请重新上传")
    job = IndexJob(
        course_id=request.course_id,
        document_id=document_id,
        storage_path=storage_path,
        original_name=request.original_name,
        content_hash=request.content_hash,
        embedding_model=request.embedding_model,
        processing_version=request.processing_version,
    )
    result = service.index(job)
    return IndexResponse(
        document_id=document_id,
        status="READY",
        chunk_count=result.chunk_count,
        embedding_model=result.embedding_model,
        vector_dimension=result.vector_dimension,
    )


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
    service.store.delete(document_id)
    return Response(status_code=status.HTTP_204_NO_CONTENT)
