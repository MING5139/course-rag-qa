package com.courserag.backend.document;

import com.courserag.backend.rag.RagGateway;
import com.courserag.backend.rag.RagIndexCommand;
import com.courserag.backend.rag.RagIndexResult;
import com.courserag.backend.rag.RagServiceException;
import com.courserag.backend.rag.RagServiceProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Async;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

@Service
public class DocumentProcessingService {
    private static final Logger log = LoggerFactory.getLogger(DocumentProcessingService.class);

    private final DocumentRepository documentRepository;
    private final DocumentStorage documentStorage;
    private final RagGateway ragGateway;
    private final RagServiceProperties properties;

    public DocumentProcessingService(DocumentRepository documentRepository, DocumentStorage documentStorage,
                                     RagGateway ragGateway, RagServiceProperties properties) {
        this.documentRepository = documentRepository;
        this.documentStorage = documentStorage;
        this.ragGateway = ragGateway;
        this.properties = properties;
    }

    @Async("documentTaskExecutor")
    public void processAsync(UUID documentId, long processingVersion) {
        if (documentRepository.markParsing(documentId, processingVersion, Instant.now()) != 1) {
            return;
        }
        try {
            Optional<DocumentProcessingSnapshot> snapshot = documentRepository
                    .findProcessingSnapshot(documentId, processingVersion);
            if (snapshot.isEmpty()) {
                return;
            }
            RagIndexCommand command = toCommand(snapshot.get(), processingVersion);
            RagIndexResult result = ragGateway.index(command);
            if (!command.embeddingModel().equals(result.embeddingModel())) {
                throw new RagServiceException("建库使用的 Embedding 模型与当前配置不一致", false, false, null);
            }
            documentRepository.markReady(documentId, processingVersion, result.chunkCount(), Instant.now());
        } catch (RagServiceException exception) {
            fail(documentId, processingVersion, exception.getSafeMessage(), exception);
        } catch (RuntimeException exception) {
            fail(documentId, processingVersion, "资料处理失败，请重新解析", exception);
        }
    }

    private RagIndexCommand toCommand(DocumentProcessingSnapshot snapshot, long processingVersion) {
        String absolutePath = documentStorage.resolve(snapshot.storagePath()).toString();
        return new RagIndexCommand(snapshot.courseId(), snapshot.documentId(), absolutePath,
                snapshot.originalName(), snapshot.contentHash(), properties.getEmbeddingModel(), processingVersion);
    }

    private void fail(UUID documentId, long processingVersion, String reason, Exception exception) {
        String safeReason = reason.length() > 1000 ? reason.substring(0, 1000) : reason;
        documentRepository.markFailed(documentId, processingVersion, safeReason, Instant.now());
        log.error("Document indexing failed: documentId={}, processingVersion={}",
                documentId, processingVersion, exception);
    }
}
