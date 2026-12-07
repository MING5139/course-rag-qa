package com.courserag.backend.rag;

import java.util.UUID;

public record RagIndexResult(
        UUID documentId,
        String status,
        int chunkCount,
        String embeddingModel,
        int vectorDimension
) {
}
