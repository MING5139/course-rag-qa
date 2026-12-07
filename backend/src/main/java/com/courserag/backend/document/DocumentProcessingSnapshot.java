package com.courserag.backend.document;

import java.util.UUID;

public record DocumentProcessingSnapshot(
        UUID courseId,
        UUID documentId,
        String storagePath,
        String originalName,
        String contentHash
) {
}
