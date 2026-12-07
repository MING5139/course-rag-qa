package com.courserag.backend.document;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.web.MockMultipartFile;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class LocalDocumentStorageTest {
    @TempDir
    Path temporaryDirectory;

    @Test
    void storesWithServerGeneratedPathAndSha256() throws Exception {
        DocumentProperties properties = new DocumentProperties();
        properties.setStorageRoot(temporaryDirectory);
        LocalDocumentStorage storage = new LocalDocumentStorage(properties);
        UUID courseId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        byte[] content = "%PDF-real-content".getBytes(StandardCharsets.UTF_8);

        StoredDocument stored = storage.store(courseId, documentId, "pdf",
                new MockMultipartFile("file", "../../untrusted.pdf", "application/pdf", content));

        assertThat(stored.storagePath()).isEqualTo(courseId + "/" + documentId + ".pdf");
        assertThat(storage.resolve(stored.storagePath())).isEqualTo(temporaryDirectory.resolve(courseId + "/" + documentId + ".pdf"));
        assertThat(Files.readAllBytes(storage.resolve(stored.storagePath()))).isEqualTo(content);
        assertThat(stored.contentHash()).isEqualTo(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(content)));
        try (var paths = Files.list(storage.resolve(courseId + "/"))) {
            assertThat(paths.filter(path -> path.toString().endsWith(".upload")).count()).isZero();
        }

        storage.delete(stored.storagePath());
        assertThat(Files.exists(storage.resolve(stored.storagePath()))).isFalse();
        storage.delete(stored.storagePath());
    }

    @Test
    void rejectsStoragePathTraversal() {
        DocumentProperties properties = new DocumentProperties();
        properties.setStorageRoot(temporaryDirectory);
        LocalDocumentStorage storage = new LocalDocumentStorage(properties);

        assertThatThrownBy(() -> storage.resolve("../outside.pdf"))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("越界");
    }
}
