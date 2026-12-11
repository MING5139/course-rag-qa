package com.courserag.backend.document;

import com.courserag.backend.rag.RagGateway;
import com.courserag.backend.rag.RagIndexState;
import com.courserag.backend.rag.RagIndexStates;
import com.courserag.backend.rag.RagServiceException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;

@Service
public class DocumentIndexConsistencyService {

    private static final Logger log = LoggerFactory.getLogger(DocumentIndexConsistencyService.class);

    private final DocumentRepository documentRepository;
    private final RagGateway ragGateway;

    public DocumentIndexConsistencyService(DocumentRepository documentRepository, RagGateway ragGateway) {
        this.documentRepository = documentRepository;
        this.ragGateway = ragGateway;
    }

    @Scheduled(
            fixedDelayString = "${app.documents.consistency-check-interval-ms:1800000}",
            initialDelayString = "${app.documents.consistency-check-initial-delay-ms:120000}"
    )
    void checkIndexConsistency() {
        RagIndexStates indexStates;
        try {
            indexStates = ragGateway.indexStates();
        } catch (RagServiceException exception) {
            log.warn("Index consistency check skipped: reason={}", exception.getSafeMessage());
            return;
        }
        Map<UUID, Document> documents = documentRepository.findAll().stream()
                .collect(Collectors.toMap(Document::getId, Function.identity()));
        Set<UUID> indexed = new HashSet<>();
        int residualCleaned = 0;
        int residualFailed = 0;
        int drifted = 0;
        for (RagIndexState state : indexStates.states()) {
            indexed.add(state.documentId());
            Document document = documents.get(state.documentId());
            if (document == null || document.getStatus() == DocumentStatus.FAILED) {
                if (deleteResidualIndex(state.documentId())) {
                    residualCleaned++;
                } else {
                    residualFailed++;
                }
                continue;
            }
            if (document.getStatus() == DocumentStatus.READY && isDrifted(document, state)) {
                drifted++;
                log.warn("Document index drift detected: documentId={}, businessChunkCount={}, "
                                + "indexChunkCount={}, storedChunkCount={}",
                        state.documentId(), document.getChunkCount(), state.chunkCount(), state.storedChunkCount());
            }
        }
        List<UUID> missing = documents.values().stream()
                .filter(document -> document.getStatus() == DocumentStatus.READY)
                .map(Document::getId)
                .filter(id -> !indexed.contains(id))
                .toList();
        missing.forEach(id -> log.warn("Ready document has no RAG index, reparse to rebuild: documentId={}", id));
        if (indexStates.truncated()) {
            log.warn("Index state list was truncated, consistency result is incomplete");
        }
        log.info("Index consistency check completed: indexedStates={}, residualCleaned={}, residualFailed={}, "
                        + "drifted={}, missing={}, truncated={}",
                indexStates.states().size(), residualCleaned, residualFailed, drifted, missing.size(),
                indexStates.truncated());
    }

    private boolean isDrifted(Document document, RagIndexState state) {
        Integer businessChunkCount = document.getChunkCount();
        return businessChunkCount == null
                || businessChunkCount != state.storedChunkCount()
                || state.chunkCount() != state.storedChunkCount();
    }

    private boolean deleteResidualIndex(UUID documentId) {
        try {
            ragGateway.deleteIndex(documentId);
            log.info("Residual index removed: documentId={}", documentId);
            return true;
        } catch (RagServiceException exception) {
            log.warn("Residual index removal failed and will be retried on the next check: documentId={}, reason={}",
                    documentId, exception.getSafeMessage());
            return false;
        }
    }
}
