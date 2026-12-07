package com.courserag.backend.document;

public record StoredDocument(
        String storagePath,
        long sizeBytes,
        String contentHash
) {
}
