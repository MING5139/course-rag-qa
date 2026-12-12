package com.courserag.backend.document;

import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Modifying;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public interface DocumentRepository extends JpaRepository<Document, UUID> {
    List<Document> findByCourseIdOrderByCreatedAtDesc(UUID courseId);

    List<Document> findByCourseIdAndStatusOrderByCreatedAtAsc(UUID courseId, DocumentStatus status);

    @Query("select d from Document d join fetch d.course " +
            "where d.status in :statuses and d.updatedAt < :updatedBefore order by d.updatedAt asc")
    List<Document> findByStatusInAndUpdatedAtBefore(@Param("statuses") Collection<DocumentStatus> statuses,
                                                    @Param("updatedBefore") Instant updatedBefore);

    long countByCourseId(UUID courseId);

    long countByCourseIdAndStatus(UUID courseId, DocumentStatus status);

    @Query("select new com.courserag.backend.document.DocumentCountProjection(" +
            "d.course.id, count(d), sum(case when d.status = :ready then 1 else 0 end)) " +
            "from Document d where d.course.id in :courseIds group by d.course.id")
    List<DocumentCountProjection> countDocumentsByCourseIds(@Param("courseIds") Collection<UUID> courseIds,
                                                            @Param("ready") DocumentStatus ready);

    boolean existsByCourseId(UUID courseId);

    boolean existsByCourseIdAndContentHash(UUID courseId, String contentHash);

    @Query("select new com.courserag.backend.document.DocumentProcessingSnapshot(" +
            "d.course.id, d.id, d.storagePath, d.originalName, d.contentHash) " +
            "from Document d where d.id = :id and d.processingVersion = :version and d.status = 'PARSING'")
    Optional<DocumentProcessingSnapshot> findProcessingSnapshot(@Param("id") UUID id, @Param("version") long version);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update Document d set d.status = 'PARSING', d.failureReason = null, d.updatedAt = :now " +
            "where d.id = :id and d.processingVersion = :version and d.status = 'PENDING'")
    int markParsing(@Param("id") UUID id, @Param("version") long version, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update Document d set d.status = 'READY', d.failureReason = null, d.chunkCount = :chunkCount, " +
            "d.updatedAt = :now where d.id = :id and d.processingVersion = :version and d.status = 'PARSING'")
    int markReady(@Param("id") UUID id, @Param("version") long version,
                  @Param("chunkCount") int chunkCount, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update Document d set d.status = 'FAILED', d.failureReason = :reason, d.updatedAt = :now " +
            "where d.id = :id and d.processingVersion = :version and d.status = 'PARSING'")
    int markFailed(@Param("id") UUID id, @Param("version") long version,
                   @Param("reason") String reason, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update Document d set d.status = 'PENDING', d.failureReason = null, d.chunkCount = null, " +
            "d.retryCount = d.retryCount + 1, d.processingVersion = d.processingVersion + 1, d.updatedAt = :now " +
            "where d.id = :id and d.status in ('READY', 'FAILED')")
    int markPendingForReparse(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update Document d set d.status = 'FAILED', d.failureReason = :reason, d.updatedAt = :now " +
            "where d.id = :id and d.status in ('READY', 'FAILED')")
    int markDeletionFailed(@Param("id") UUID id, @Param("reason") String reason, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update Document d set d.status = 'PENDING', d.failureReason = null, d.chunkCount = null, " +
            "d.retryCount = d.retryCount + 1, d.processingVersion = d.processingVersion + 1, d.updatedAt = :now " +
            "where d.id = :id and d.status in ('PENDING', 'PARSING')")
    int markPendingForRecovery(@Param("id") UUID id, @Param("now") Instant now);

    @Modifying(flushAutomatically = true, clearAutomatically = true)
    @Transactional
    @Query("update Document d set d.status = 'FAILED', d.failureReason = :reason, d.updatedAt = :now " +
            "where d.id = :id and d.status in ('PENDING', 'PARSING')")
    int markStuckFailed(@Param("id") UUID id, @Param("reason") String reason, @Param("now") Instant now);
}
