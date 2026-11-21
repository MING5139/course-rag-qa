from fastapi import FastAPI
from pydantic import BaseModel

app = FastAPI(
    title="Course RAG QA - RAG Service",
    version="0.1.0",
    description="Internal service for document indexing and grounded course QA.",
)


class HealthResponse(BaseModel):
    status: str
    service: str
    version: str


@app.get("/internal/health", response_model=HealthResponse, tags=["system"])
def health() -> HealthResponse:
    return HealthResponse(
        status="UP",
        service="course-rag-qa-rag-service",
        version=app.version,
    )
