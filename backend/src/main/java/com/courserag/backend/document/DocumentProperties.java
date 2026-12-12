package com.courserag.backend.document;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;
import java.time.Duration;

@ConfigurationProperties("app.documents")
public class DocumentProperties {
    private Path storageRoot = Path.of("storage/uploads");
    private long maxFileSizeBytes = 50L * 1024 * 1024;
    private long maxUncompressedBytes = 200L * 1024 * 1024;
    private int maxDocumentsPerCourse = 50;
    private Duration staleAfter = Duration.ofMinutes(15);
    private long recoveryIntervalMs = 600_000;
    private int maxRecoveryAttempts = 3;

    public Path getStorageRoot() { return storageRoot; }
    public void setStorageRoot(Path storageRoot) { this.storageRoot = storageRoot; }
    public long getMaxFileSizeBytes() { return maxFileSizeBytes; }
    public void setMaxFileSizeBytes(long maxFileSizeBytes) { this.maxFileSizeBytes = maxFileSizeBytes; }
    public long getMaxUncompressedBytes() { return maxUncompressedBytes; }
    public void setMaxUncompressedBytes(long maxUncompressedBytes) { this.maxUncompressedBytes = maxUncompressedBytes; }
    public int getMaxDocumentsPerCourse() { return maxDocumentsPerCourse; }
    public void setMaxDocumentsPerCourse(int maxDocumentsPerCourse) { this.maxDocumentsPerCourse = maxDocumentsPerCourse; }
    public Duration getStaleAfter() { return staleAfter; }
    public void setStaleAfter(Duration staleAfter) { this.staleAfter = staleAfter; }
    public long getRecoveryIntervalMs() { return recoveryIntervalMs; }
    public void setRecoveryIntervalMs(long recoveryIntervalMs) { this.recoveryIntervalMs = recoveryIntervalMs; }
    public int getMaxRecoveryAttempts() { return maxRecoveryAttempts; }
    public void setMaxRecoveryAttempts(int maxRecoveryAttempts) { this.maxRecoveryAttempts = maxRecoveryAttempts; }
}
