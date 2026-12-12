package com.courserag.backend.document;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.course.Course;
import com.courserag.backend.rag.RagServiceException;
import com.courserag.backend.rag.RagGateway;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.web.multipart.MultipartFile;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

@Service
public class DocumentService {
    private static final Logger log = LoggerFactory.getLogger(DocumentService.class);

    private final DocumentRepository documentRepository;
    private final ResourceAccessService resourceAccessService;
    private final DocumentFileValidator fileValidator;
    private final DocumentStorage documentStorage;
    private final DocumentProcessingService processingService;
    private final RagGateway ragGateway;
    private final DocumentProperties properties;

    public DocumentService(DocumentRepository documentRepository, ResourceAccessService resourceAccessService,
                           DocumentFileValidator fileValidator, DocumentStorage documentStorage,
                           DocumentProcessingService processingService, RagGateway ragGateway,
                           DocumentProperties properties) {
        this.documentRepository = documentRepository;
        this.resourceAccessService = resourceAccessService;
        this.fileValidator = fileValidator;
        this.documentStorage = documentStorage;
        this.processingService = processingService;
        this.ragGateway = ragGateway;
        this.properties = properties;
    }

    public List<DocumentResponse> list(UUID courseId, AuthenticatedUser user) {
        resourceAccessService.requireManagedCourse(courseId, user);
        return documentRepository.findByCourseIdOrderByCreatedAtDesc(courseId).stream()
                .map(DocumentResponse::from).toList();
    }

    public DocumentResponse upload(UUID courseId, MultipartFile file, AuthenticatedUser user) {
        Course course = resourceAccessService.requireManagedCourse(courseId, user);
        if (documentRepository.countByCourseId(courseId) >= properties.getMaxDocumentsPerCourse()) {
            throw ApiException.conflict("DOCUMENT_LIMIT_REACHED", "每门课程最多保存 50 份资料");
        }
        ValidatedDocumentFile validated = fileValidator.validate(file);
        UUID documentId = UUID.randomUUID();
        StoredDocument stored = documentStorage.store(courseId, documentId, validated.extension(), file);
        Document saved;
        try {
            if (documentRepository.existsByCourseIdAndContentHash(courseId, stored.contentHash())) {
                throw ApiException.conflict("DUPLICATE_DOCUMENT", "该文件已上传到当前课程，可直接使用或重新解析");
            }
            Document document = new Document(documentId, course, validated.originalName(), stored.storagePath(),
                    validated.mimeType(), stored.sizeBytes(), stored.contentHash());
            saved = documentRepository.saveAndFlush(document);
        } catch (RuntimeException exception) {
            deleteStoredFileQuietly(stored, exception, courseId, user);
            if (exception instanceof DataIntegrityViolationException) {
                throw ApiException.conflict("DUPLICATE_DOCUMENT", "该文件已上传到当前课程");
            }
            throw exception;
        }
        try {
            processingService.processAsync(saved.getId(), saved.getProcessingVersion());
        } catch (TaskRejectedException exception) {
            documentRepository.markStuckFailed(
                    saved.getId(), "资料处理队列已满，请稍后重新解析", Instant.now());
            log.warn("Document processing submission rejected: documentId={}, courseId={}, teacherId={}",
                    saved.getId(), courseId, user.id(), exception);
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROCESSING_QUEUE_FULL",
                    "资料处理队列已满，资料已保存，请稍后在资料列表中重新解析");
        }
        return DocumentResponse.from(saved);
    }

    private void deleteStoredFileQuietly(
            StoredDocument stored, RuntimeException original, UUID courseId, AuthenticatedUser user) {
        try {
            documentStorage.delete(stored.storagePath());
        } catch (RuntimeException cleanupFailure) {
            original.addSuppressed(cleanupFailure);
            log.warn("Uploaded file cleanup failed: courseId={}, teacherId={}", courseId, user.id(), cleanupFailure);
        }
    }

    public DocumentResponse reparse(UUID documentId, AuthenticatedUser user) {
        Document document = resourceAccessService.requireManagedDocument(documentId, user);
        if (document.getStatus() != DocumentStatus.READY && document.getStatus() != DocumentStatus.FAILED) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "只有可用或失败的资料可以重新解析");
        }
        long nextVersion = document.getProcessingVersion() + 1;
        if (documentRepository.markPendingForReparse(documentId, Instant.now()) != 1) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "资料状态已变化，请刷新后重试");
        }
        processingService.processAsync(documentId, nextVersion);
        Document updated = documentRepository.findById(documentId).orElseThrow();
        return DocumentResponse.from(updated);
    }

    public void delete(UUID documentId, AuthenticatedUser user) {
        Document document = resourceAccessService.requireManagedDocument(documentId, user);
        if (document.getStatus() == DocumentStatus.PENDING || document.getStatus() == DocumentStatus.PARSING) {
            throw ApiException.conflict("INVALID_STATE_TRANSITION", "请等待当前处理任务结束后再删除资料");
        }
        try {
            ragGateway.deleteIndex(documentId);
        } catch (RagServiceException exception) {
            log.warn("Document index deletion failed: documentId={}, teacherId={}", documentId, user.id(), exception);
            HttpStatus status = exception.isTimeout() ? HttpStatus.GATEWAY_TIMEOUT : HttpStatus.BAD_GATEWAY;
            String code = exception.isTimeout() ? "UPSTREAM_TIMEOUT" : "UPSTREAM_SERVICE_ERROR";
            throw new ApiException(status, code, exception.getSafeMessage() + "，资料尚未删除，请稍后重试");
        }
        try {
            documentStorage.delete(document.getStoragePath());
        } catch (ApiException exception) {
            documentRepository.markDeletionFailed(documentId, "索引已删除，但原始文件清理失败，请重试删除", Instant.now());
            log.warn("Document file deletion failed after index removal: documentId={}, teacherId={}",
                    documentId, user.id(), exception);
            throw exception;
        }
        documentRepository.delete(document);
        documentRepository.flush();
        log.info("Document deleted: documentId={}, teacherId={}", documentId, user.id());
    }
}
