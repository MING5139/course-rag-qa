package com.courserag.backend.document;

import com.courserag.backend.common.api.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.multipart.MultipartFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.UUID;

@Component
public class LocalDocumentStorage implements DocumentStorage {
    private static final Logger log = LoggerFactory.getLogger(LocalDocumentStorage.class);

    private final Path root;

    public LocalDocumentStorage(DocumentProperties properties) {
        this.root = properties.getStorageRoot().toAbsolutePath().normalize();
    }

    @Override
    public StoredDocument store(UUID courseId, UUID documentId, String extension, MultipartFile file) {
        Path directory = safeResolve(courseId + "/");
        Path target = safeResolve(courseId + "/" + documentId + "." + extension);
        Path temporary = directory.resolve(documentId + ".upload");
        try {
            Files.createDirectories(directory);
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            long size;
            try (InputStream fileInput = file.getInputStream();
                 DigestInputStream input = new DigestInputStream(fileInput, digest);
                 var output = Files.newOutputStream(temporary)) {
                size = input.transferTo(output);
            }
            move(temporary, target);
            String relativePath = courseId + "/" + documentId + "." + extension;
            return new StoredDocument(relativePath, size, HexFormat.of().formatHex(digest.digest()));
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("JDK 不支持 SHA-256", exception);
        } catch (IOException exception) {
            log.error("Document storage failed: courseId={}, documentId={}", courseId, documentId, exception);
            deleteQuietly(temporary);
            deleteQuietly(target);
            throw ApiException.internal("FILE_STORAGE_ERROR", "资料保存失败，请稍后重试");
        }
    }

    @Override
    public void delete(String storagePath) {
        try {
            Files.deleteIfExists(safeResolve(storagePath));
        } catch (IOException exception) {
            log.error("Document file deletion failed", exception);
            throw ApiException.internal("FILE_DELETE_FAILED", "原始文件清理失败，请重试删除");
        }
    }

    @Override
    public Path resolve(String storagePath) {
        return safeResolve(storagePath);
    }

    private Path safeResolve(String storagePath) {
        if (storagePath == null || storagePath.isBlank()) {
            throw new IllegalArgumentException("存储路径不能为空");
        }
        Path resolved = root.resolve(storagePath).normalize();
        if (resolved.equals(root) || !resolved.startsWith(root)) {
            throw new IllegalArgumentException("存储路径越界");
        }
        return resolved;
    }

    private void move(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException exception) {
            Files.move(source, target);
        }
    }

    private void deleteQuietly(Path path) {
        try {
            Files.deleteIfExists(path);
        } catch (IOException ignored) {
            // Best-effort cleanup only; the original storage failure is returned to the caller.
        }
    }
}
