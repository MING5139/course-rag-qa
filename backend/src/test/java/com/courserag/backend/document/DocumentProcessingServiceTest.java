package com.courserag.backend.document;

import com.courserag.backend.rag.RagGateway;
import com.courserag.backend.rag.RagIndexCommand;
import com.courserag.backend.rag.RagIndexResult;
import com.courserag.backend.rag.RagServiceException;
import com.courserag.backend.rag.RagServiceProperties;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentProcessingServiceTest {
    @Mock DocumentRepository documentRepository;
    @Mock DocumentStorage documentStorage;
    @Mock RagGateway ragGateway;

    private DocumentProcessingService processingService;
    private UUID documentId;
    private UUID courseId;

    @BeforeEach
    void setUp() {
        RagServiceProperties properties = new RagServiceProperties();
        processingService = new DocumentProcessingService(documentRepository, documentStorage, ragGateway, properties);
        documentId = UUID.randomUUID();
        courseId = UUID.randomUUID();
    }

    @Test
    void successfulTaskTransitionsPendingToParsingThenReady() {
        snapshot(0, "hashing-local-v1");
        when(ragGateway.index(any())).thenReturn(new RagIndexResult(documentId, "READY", 12, "hashing-local-v1", 1536));

        processingService.processAsync(documentId, 0);

        var order = org.mockito.Mockito.inOrder(documentRepository, ragGateway);
        var commandCaptor = org.mockito.ArgumentCaptor.forClass(RagIndexCommand.class);
        order.verify(documentRepository).markParsing(eq(documentId), eq(0L), any());
        order.verify(ragGateway).index(commandCaptor.capture());
        order.verify(documentRepository).markReady(eq(documentId), eq(0L), eq(12), any());
        org.assertj.core.api.Assertions.assertThat(commandCaptor.getValue().processingVersion()).isZero();
        verify(documentRepository, never()).markFailed(any(), anyLong(), anyString(), any());
    }

    @Test
    void duplicateTaskCannotStartOrOverwriteResult() {
        when(documentRepository.markParsing(eq(documentId), eq(0L), any())).thenReturn(0);

        processingService.processAsync(documentId, 0);

        verify(ragGateway, never()).index(any());
        verify(documentRepository, never()).markReady(any(), anyLong(), anyInt(), any());
        verify(documentRepository, never()).markFailed(any(), anyLong(), anyString(), any());
    }

    @Test
    void upstreamFailureBecomesFailedWithReadableReason() {
        snapshot(1, "hashing-local-v1");
        when(ragGateway.index(any())).thenThrow(new RagServiceException("RAG 服务响应超时", true, true, null));

        processingService.processAsync(documentId, 1);

        verify(documentRepository).markFailed(eq(documentId), eq(1L), eq("RAG 服务响应超时"), any());
        verify(documentRepository, never()).markReady(any(), anyLong(), anyInt(), any());
    }

    @Test
    void embeddingModelMismatchCannotBecomeReady() {
        snapshot(0, "hashing-local-v1");
        when(ragGateway.index(any())).thenReturn(new RagIndexResult(documentId, "READY", 12, "other-model", 1536));

        processingService.processAsync(documentId, 0);

        verify(documentRepository).markFailed(eq(documentId), eq(0L), anyString(), any());
        verify(documentRepository, never()).markReady(any(), anyLong(), anyInt(), any());
    }

    private void snapshot(long version, String embeddingModel) {
        when(documentRepository.markParsing(eq(documentId), eq(version), any())).thenReturn(1);
        when(documentRepository.findProcessingSnapshot(documentId, version))
                .thenReturn(Optional.of(new DocumentProcessingSnapshot(courseId, documentId,
                        courseId + "/" + documentId + ".pdf", "chapter.pdf", "a".repeat(64))));
        when(documentStorage.resolve(any())).thenReturn(Path.of("internal-path.pdf"));
        RagServiceProperties properties = new RagServiceProperties();
        properties.setEmbeddingModel(embeddingModel);
        processingService = new DocumentProcessingService(documentRepository, documentStorage, ragGateway, properties);
    }
}
