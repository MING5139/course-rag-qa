package com.courserag.backend.document;

public record ValidatedDocumentFile(
        String originalName,
        String extension,
        String mimeType
) {
}
