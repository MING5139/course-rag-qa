package com.courserag.backend.conversation;

import java.util.UUID;

public record CitationResponse(
        int number,
        UUID chunkId,
        UUID documentId,
        String documentName,
        String location,
        String excerpt
) {
}
