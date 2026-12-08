package com.courserag.backend.rag;

import java.util.UUID;

public record RagIndexCommand(
        UUID courseId,
        UUID documentId,
        String storagePath,
        String originalName,
        String contentHash,
        String embeddingModel,
        long processingVersion
) {
}
