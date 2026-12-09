package com.courserag.backend.document;

import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import com.courserag.backend.common.api.ApiException;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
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

    @Test
    void logsOriginalIOExceptionWhenStorageFails() throws Exception {
        Path invalidRoot = Files.createFile(temporaryDirectory.resolve("not-a-directory"));
        DocumentProperties properties = new DocumentProperties();
        properties.setStorageRoot(invalidRoot);
        LocalDocumentStorage storage = new LocalDocumentStorage(properties);
        UUID courseId = UUID.randomUUID();
        UUID documentId = UUID.randomUUID();
        Logger logger = (Logger) LoggerFactory.getLogger(LocalDocumentStorage.class);
        ListAppender<ILoggingEvent> events = new ListAppender<>();
        events.start();
        logger.addAppender(events);

        try {
            assertThatThrownBy(() -> storage.store(courseId, documentId, "pdf",
                    new MockMultipartFile("file", "test.pdf", "application/pdf", new byte[]{1})))
                    .isInstanceOf(ApiException.class);
        } finally {
            logger.detachAppender(events);
            events.stop();
        }

        assertThat(events.list).anySatisfy(event -> {
            assertThat(event.getFormattedMessage()).contains(courseId.toString(), documentId.toString());
            assertThat(event.getThrowableProxy()).isNotNull();
        });
    }
}
