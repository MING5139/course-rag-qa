package com.courserag.backend.rag;

import java.util.UUID;

public record RagIndexState(
        UUID documentId,
        UUID courseId,
        long processingVersion,
        String embeddingModel,
        int vectorDimension,
        int chunkCount,
        int storedChunkCount
) {
}
