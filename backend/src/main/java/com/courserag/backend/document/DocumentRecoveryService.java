package com.courserag.backend.document;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;

@Service
public class DocumentRecoveryService {
    private static final Logger log = LoggerFactory.getLogger(DocumentRecoveryService.class);

    private final DocumentRepository documentRepository;
    private final DocumentProcessingService processingService;
    private final DocumentProperties properties;

    public DocumentRecoveryService(DocumentRepository documentRepository,
                                   DocumentProcessingService processingService,
                                   DocumentProperties properties) {
        this.documentRepository = documentRepository;
        this.processingService = processingService;
        this.properties = properties;
    }

    @EventListener(ApplicationReadyEvent.class)
    public void recoverInterruptedDocumentsOnStartup() {
        recover(Instant.now());
    }

    @Scheduled(fixedDelayString = "${app.documents.recovery-interval-ms:600000}")
    public void recoverStaleDocuments() {
        recover(Instant.now().minus(properties.getStaleAfter()));
    }

    void recover(Instant staleBefore) {
        List<Document> interrupted = documentRepository.findByStatusInAndUpdatedAtBefore(
                List.of(DocumentStatus.PENDING, DocumentStatus.PARSING), staleBefore);
        for (Document document : interrupted) {
            if (document.getRetryCount() >= properties.getMaxRecoveryAttempts()) {
                documentRepository.markStuckFailed(document.getId(), "资料处理多次中断，请重新解析", Instant.now());
                log.warn("Document recovery gave up: documentId={}, courseId={}, retryCount={}",
                        document.getId(), document.getCourse().getId(), document.getRetryCount());
                continue;
            }
            long nextVersion = document.getProcessingVersion() + 1;
            if (documentRepository.markPendingForRecovery(document.getId(), Instant.now()) != 1) {
                continue;
            }
            log.info("Document recovery requeued: documentId={}, courseId={}, processingVersion={}, retryCount={}",
                    document.getId(), document.getCourse().getId(), nextVersion, document.getRetryCount() + 1);
            try {
                processingService.processAsync(document.getId(), nextVersion);
            } catch (RuntimeException exception) {
                log.warn("Document recovery could not be submitted: documentId={}, courseId={}, processingVersion={}",
                        document.getId(), document.getCourse().getId(), nextVersion, exception);
            }
        }
    }
}
