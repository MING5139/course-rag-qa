package com.courserag.backend.document;

import org.springframework.web.multipart.MultipartFile;

import java.nio.file.Path;
import java.util.UUID;

public interface DocumentStorage {
    StoredDocument store(UUID courseId, UUID documentId, String extension, MultipartFile file);

    void delete(String storagePath);

    Path resolve(String storagePath);
}
