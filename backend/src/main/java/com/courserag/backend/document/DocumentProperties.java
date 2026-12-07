package com.courserag.backend.document;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.nio.file.Path;

@ConfigurationProperties("app.documents")
public class DocumentProperties {
    private Path storageRoot = Path.of("storage/uploads");
    private long maxFileSizeBytes = 50L * 1024 * 1024;
    private int maxDocumentsPerCourse = 50;

    public Path getStorageRoot() { return storageRoot; }
    public void setStorageRoot(Path storageRoot) { this.storageRoot = storageRoot; }
    public long getMaxFileSizeBytes() { return maxFileSizeBytes; }
    public void setMaxFileSizeBytes(long maxFileSizeBytes) { this.maxFileSizeBytes = maxFileSizeBytes; }
    public int getMaxDocumentsPerCourse() { return maxDocumentsPerCourse; }
    public void setMaxDocumentsPerCourse(int maxDocumentsPerCourse) { this.maxDocumentsPerCourse = maxDocumentsPerCourse; }
}
