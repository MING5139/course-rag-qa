import threading
import uuid
from contextlib import contextmanager
from typing import Any

import psycopg
from psycopg.types.json import Jsonb
from psycopg_pool import ConnectionPool

from app.documents import DocumentChunk
from app.errors import IndexResult, ModelConflictError, ServiceError
from app.indexing import IndexJob
from app.migrations import psycopg_dsn

POOL_MIN_SIZE = 1
POOL_MAX_SIZE = 8
POOL_ACQUIRE_TIMEOUT_SECONDS = 5.0

_pools: dict[str, ConnectionPool] = {}
_pools_lock = threading.Lock()


def get_connection_pool(database_url: str) -> ConnectionPool:
    """Return the process-wide pool for *database_url*, creating it on first use."""
    dsn = psycopg_dsn(database_url)
    with _pools_lock:
        pool = _pools.get(dsn)
        if pool is None or pool.closed:
            pool = ConnectionPool(
                dsn,
                min_size=POOL_MIN_SIZE,
                max_size=POOL_MAX_SIZE,
                timeout=POOL_ACQUIRE_TIMEOUT_SECONDS,
                open=True,
            )
            _pools[dsn] = pool
        return pool


def close_connection_pools() -> None:
    with _pools_lock:
        pools = list(_pools.values())
        _pools.clear()
    for pool in pools:
        pool.close()


class VectorIndexRepository:
    def __init__(self, database_url: str, pool: ConnectionPool | None = None) -> None:
        self.database_url = database_url
        self._pool = pool

    @contextmanager
    def _connection(self):
        pool = self._pool or get_connection_pool(self.database_url)
        with pool.connection() as connection:
            yield connection

    def find_idempotent(
        self, job: IndexJob, model: str, dimension: int
    ) -> IndexResult | None:
        try:
            with self._connection() as connection:
                return self._idempotent_result(connection, job, model, dimension)
        except ServiceError:
            raise
        except psycopg.Error as exception:
            raise self._storage_error(exception) from exception

    def replace(
        self,
        job: IndexJob,
        model: str,
        dimension: int,
        chunks: list[DocumentChunk],
        vectors: list[list[float]],
    ) -> IndexResult:
        try:
            with self._connection() as connection:
                with connection.transaction():
                    connection.execute(
                        "SELECT pg_advisory_xact_lock(hashtext(%s))",
                        (f"course-rag-index:{job.course_id}",),
                    )
                    replay = self._idempotent_result(connection, job, model, dimension)
                    if replay:
                        return replay
                    self._check_course_model(connection, job, model, dimension)
                    connection.execute(
                        "DELETE FROM rag.document_chunks WHERE document_id = %s",
                        (job.document_id,),
                    )
                    rows = [self._row(job, model, dimension, chunk, vector)
                            for chunk, vector in zip(chunks, vectors, strict=True)]
                    with connection.cursor() as cursor:
                        cursor.executemany(
                            """
                            INSERT INTO rag.document_chunks (
                                chunk_id, course_id, document_id, document_name, content_hash,
                                chunk_index, source_location, content, original_text,
                                embedding_model, vector_dimension, embedding
                            ) VALUES (
                                %(chunk_id)s, %(course_id)s, %(document_id)s, %(document_name)s,
                                %(content_hash)s, %(chunk_index)s, %(source_location)s,
                                %(content)s, %(original_text)s, %(embedding_model)s,
                                %(vector_dimension)s, %(embedding)s::vector
                            )
                            """,
                            rows,
                        )
                    connection.execute(
                        """
                        INSERT INTO rag.document_index_state (
                            document_id, course_id, content_hash, processing_version,
                            embedding_model, vector_dimension, chunk_count, updated_at
                        ) VALUES (%s, %s, %s, %s, %s, %s, %s, CURRENT_TIMESTAMP)
                        ON CONFLICT (document_id) DO UPDATE SET
                            course_id = EXCLUDED.course_id,
                            content_hash = EXCLUDED.content_hash,
                            processing_version = EXCLUDED.processing_version,
                            embedding_model = EXCLUDED.embedding_model,
                            vector_dimension = EXCLUDED.vector_dimension,
                            chunk_count = EXCLUDED.chunk_count,
                            updated_at = CURRENT_TIMESTAMP
                        """,
                        (
                            job.document_id,
                            job.course_id,
                            job.content_hash,
                            job.processing_version,
                            model, dimension, len(chunks),
                        ),
                    )
                    return IndexResult(len(chunks), model, dimension)
        except ServiceError:
            raise
        except psycopg.Error as exception:
            raise self._storage_error(exception) from exception

    def delete(self, document_id: uuid.UUID) -> int:
        try:
            with self._connection() as connection:
                with connection.transaction():
                    deleted = connection.execute(
                        "DELETE FROM rag.document_chunks WHERE document_id = %s",
                        (document_id,),
                    ).rowcount
                    connection.execute(
                        "DELETE FROM rag.document_index_state WHERE document_id = %s",
                        (document_id,),
                    )
                    return deleted
        except psycopg.Error as exception:
            raise self._storage_error(exception) from exception

    def count_chunks(self, document_id: uuid.UUID) -> int:
        with self._connection() as connection:
            return connection.execute(
                "SELECT count(*) FROM rag.document_chunks WHERE document_id = %s",
                (document_id,),
            ).fetchone()[0]

    def list_index_states(self, limit: int) -> list[dict[str, Any]]:
        try:
            with self._connection() as connection:
                rows = connection.execute(
                    """
                    SELECT s.document_id, s.course_id, s.processing_version, s.embedding_model,
                           s.vector_dimension, s.chunk_count, count(c.chunk_id)
                    FROM rag.document_index_state s
                    LEFT JOIN rag.document_chunks c ON c.document_id = s.document_id
                    GROUP BY s.document_id, s.course_id, s.processing_version, s.embedding_model,
                             s.vector_dimension, s.chunk_count
                    ORDER BY s.document_id
                    LIMIT %s
                    """,
                    (limit,),
                ).fetchall()
        except psycopg.Error as exception:
            raise self._storage_error(exception) from exception
        return [
            {
                "documentId": str(row[0]),
                "courseId": str(row[1]),
                "processingVersion": row[2],
                "embeddingModel": row[3],
                "vectorDimension": row[4],
                "chunkCount": row[5],
                "storedChunkCount": row[6],
            }
            for row in rows
        ]

    def fetch_chunks(self, document_id: uuid.UUID) -> list[dict[str, Any]]:
        with self._connection() as connection:
            rows = connection.execute(
                """
                SELECT chunk_id, chunk_index, content, source_location,
                       embedding_model, vector_dimension
                FROM rag.document_chunks WHERE document_id = %s ORDER BY chunk_index
                """,
                (document_id,),
            ).fetchall()
        return [
            {
                "chunkId": str(row[0]),
                "chunkIndex": row[1],
                "content": row[2],
                "sourceLocation": row[3],
                "embeddingModel": row[4],
                "vectorDimension": row[5],
            }
            for row in rows
        ]

    def search(
        self,
        course_id: uuid.UUID,
        query_vector: list[float],
        model: str,
        dimension: int,
        ready_document_ids: list[uuid.UUID],
        limit: int = 5,
    ) -> list[dict[str, Any]]:
        if not ready_document_ids:
            return []
        vector = self._vector_literal(query_vector)
        try:
            with self._connection() as connection:
                rows = connection.execute(
                    """
                    SELECT chunk_id, document_id, document_name, original_text, source_location,
                           embedding <=> %s::vector AS distance
                    FROM rag.document_chunks
                    WHERE course_id = %s AND embedding_model = %s AND vector_dimension = %s
                      AND document_id = ANY(%s)
                    ORDER BY embedding <=> %s::vector
                    LIMIT %s
                    """,
                    (
                        vector, course_id, model, dimension, ready_document_ids,
                        vector, max(1, min(limit, 20)),
                    ),
                ).fetchall()
        except psycopg.Error as exception:
            raise ServiceError(
                503,
                "RETRIEVAL_STORAGE_ERROR",
                "课程资料检索暂时不可用，请稍后重试",
                "RETRIEVING",
                exception,
            ) from exception
        return [
            {
                "chunkId": str(row[0]),
                "documentId": str(row[1]),
                "documentName": row[2],
                "originalText": row[3],
                "sourceLocation": row[4],
                "distance": float(row[5]),
            }
            for row in rows
        ]

    def _idempotent_result(
        self,
        connection: psycopg.Connection,
        job: IndexJob,
        model: str,
        dimension: int,
    ) -> IndexResult | None:
        row = connection.execute(
            """
            SELECT processing_version, content_hash, embedding_model, vector_dimension, chunk_count
            FROM rag.document_index_state WHERE document_id = %s
            """,
            (job.document_id,),
        ).fetchone()
        if not row:
            return None
        if row[0] == job.processing_version:
            if row[1] != job.content_hash or row[2] != model or row[3] != dimension:
                raise ModelConflictError("同一处理版本的建库请求内容不一致")
            return IndexResult(row[4], model, dimension, idempotent_replay=True)
        if row[0] > job.processing_version:
            raise ModelConflictError("过期建库任务不能替换更新版本的索引")
        return None

    @staticmethod
    def _check_course_model(
        connection: psycopg.Connection,
        job: IndexJob,
        model: str,
        dimension: int,
    ) -> None:
        conflicts = connection.execute(
            """
            SELECT DISTINCT embedding_model, vector_dimension FROM rag.document_chunks
            WHERE course_id = %s AND document_id <> %s
              AND (embedding_model <> %s OR vector_dimension <> %s)
            """,
            (job.course_id, job.document_id, model, dimension),
        ).fetchall()
        if conflicts:
            raise ModelConflictError(
                "当前课程存在其他 Embedding 模型或维度的索引；"
                "请保持配置一致，或完整重建课程全部资料"
            )

    @staticmethod
    def _row(
        job: IndexJob,
        model: str,
        dimension: int,
        chunk: DocumentChunk,
        vector: list[float],
    ) -> dict[str, Any]:
        chunk_id = uuid.uuid5(
            uuid.NAMESPACE_URL,
            f"course-rag:{job.document_id}:{job.processing_version}:{chunk.chunk_index}:{job.content_hash}",
        )
        return {
            "chunk_id": chunk_id,
            "course_id": job.course_id,
            "document_id": job.document_id,
            "document_name": job.original_name,
            "content_hash": job.content_hash,
            "chunk_index": chunk.chunk_index,
            "source_location": Jsonb(chunk.location.as_dict()),
            "content": chunk.content,
            "original_text": chunk.original_text,
            "embedding_model": model,
            "vector_dimension": dimension,
            "embedding": VectorIndexRepository._vector_literal(vector),
        }

    @staticmethod
    def _vector_literal(vector: list[float]) -> str:
        return "[" + ",".join(format(value, ".12g") for value in vector) + "]"

    @staticmethod
    def _storage_error(exception: psycopg.Error) -> ServiceError:
        return ServiceError(
            503,
            "INDEX_STORAGE_ERROR",
            "向量数据库暂时不可用，请稍后重试",
            "INDEXING",
            exception,
        )
