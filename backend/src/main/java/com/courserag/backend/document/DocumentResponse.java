package com.courserag.backend.document;

import java.time.Instant;
import java.util.UUID;

public record DocumentResponse(
        UUID id,
        UUID courseId,
        String originalName,
        long sizeBytes,
        DocumentStatus status,
        String failureReason,
        int retryCount,
        Integer chunkCount,
        Instant createdAt,
        Instant updatedAt
) {
    public static DocumentResponse from(Document document) {
        return new DocumentResponse(
                document.getId(), document.getCourse().getId(), document.getOriginalName(),
                document.getSizeBytes(), document.getStatus(), document.getFailureReason(),
                document.getRetryCount(), document.getChunkCount(), document.getCreatedAt(), document.getUpdatedAt());
    }
}
