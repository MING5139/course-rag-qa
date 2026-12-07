import os
import secrets
import uuid
from pathlib import Path
from typing import Annotated, Literal

from fastapi import Depends, FastAPI, Header, HTTPException, Response, status
from pydantic import BaseModel, ConfigDict
from pydantic.alias_generators import to_camel

app = FastAPI(
    title="Course RAG QA - RAG Service",
    version="0.2.0",
    description="Internal service for document indexing and grounded course QA.",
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
    original_name: str
    content_hash: str
    embedding_model: str


class IndexResponse(ApiModel):
    document_id: uuid.UUID
    status: Literal["READY"]
    chunk_count: int
    embedding_model: str
    vector_dimension: int


def require_internal_service_token(
    token: Annotated[str | None, Header(alias="X-Internal-Service-Token")] = None,
) -> None:
    expected = os.getenv("RAG_INTERNAL_SERVICE_TOKEN", "local-rag-internal-token-change-me")
    if not token or not secrets.compare_digest(token, expected):
        raise HTTPException(
            status_code=status.HTTP_401_UNAUTHORIZED,
            detail="Invalid internal service token",
        )


@app.get("/internal/health", response_model=HealthResponse, tags=["system"])
def health() -> HealthResponse:
    return HealthResponse(
        status="UP",
        service="course-rag-qa-rag-service",
        version=app.version,
    )


@app.post(
    "/internal/documents/{document_id}/index",
    response_model=IndexResponse,
    dependencies=[Depends(require_internal_service_token)],
    tags=["M2 contract stub"],
)
def index_document(document_id: uuid.UUID, request: IndexRequest) -> IndexResponse:
    """M2 contract stub; real parsing and pgvector indexing are implemented in M3."""
    if document_id != request.document_id:
        raise HTTPException(status_code=400, detail="Document ID mismatch")
    if not Path(request.storage_path).is_file():
        raise HTTPException(status_code=422, detail="Document file is not accessible")
    return IndexResponse(
        document_id=document_id,
        status="READY",
        chunk_count=0,
        embedding_model=request.embedding_model,
        vector_dimension=0,
    )


@app.delete(
    "/internal/documents/{document_id}/index",
    status_code=status.HTTP_204_NO_CONTENT,
    dependencies=[Depends(require_internal_service_token)],
    tags=["M2 contract stub"],
)
def delete_document_index(document_id: uuid.UUID) -> Response:
    """Idempotent M2 deletion stub; M3 replaces this with actual index cleanup."""
    _ = document_id
    return Response(status_code=status.HTTP_204_NO_CONTENT)
