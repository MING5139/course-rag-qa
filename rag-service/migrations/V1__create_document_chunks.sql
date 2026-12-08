CREATE EXTENSION IF NOT EXISTS vector;
CREATE SCHEMA IF NOT EXISTS rag;

CREATE TABLE IF NOT EXISTS rag.document_chunks (
    chunk_id UUID PRIMARY KEY,
    course_id UUID NOT NULL,
    document_id UUID NOT NULL,
    document_name VARCHAR(255) NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    chunk_index INTEGER NOT NULL CHECK (chunk_index >= 0),
    source_location JSONB NOT NULL,
    content TEXT NOT NULL CHECK (btrim(content) <> ''),
    original_text TEXT NOT NULL CHECK (btrim(original_text) <> ''),
    embedding_model VARCHAR(255) NOT NULL,
    vector_dimension INTEGER NOT NULL CHECK (vector_dimension > 0),
    embedding vector NOT NULL,
    created_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT uq_document_chunk_index UNIQUE (document_id, chunk_index)
);

CREATE INDEX IF NOT EXISTS ix_chunks_course_document
    ON rag.document_chunks (course_id, document_id);

CREATE INDEX IF NOT EXISTS ix_chunks_course_model_dimension
    ON rag.document_chunks (course_id, embedding_model, vector_dimension);

CREATE TABLE IF NOT EXISTS rag.document_index_state (
    document_id UUID PRIMARY KEY,
    course_id UUID NOT NULL,
    content_hash VARCHAR(64) NOT NULL,
    processing_version BIGINT NOT NULL CHECK (processing_version >= 0),
    embedding_model VARCHAR(255) NOT NULL,
    vector_dimension INTEGER NOT NULL CHECK (vector_dimension > 0),
    chunk_count INTEGER NOT NULL CHECK (chunk_count > 0),
    updated_at TIMESTAMPTZ NOT NULL DEFAULT CURRENT_TIMESTAMP
);

CREATE INDEX IF NOT EXISTS ix_index_state_course
    ON rag.document_index_state (course_id);
