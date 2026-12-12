package com.courserag.backend.document;

import com.courserag.backend.course.Course;
import com.courserag.backend.rag.RagGateway;
import com.courserag.backend.rag.RagIndexState;
import com.courserag.backend.rag.RagIndexStates;
import com.courserag.backend.rag.RagServiceException;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentIndexConsistencyServiceTest {
    @Mock DocumentRepository documentRepository;
    @Mock RagGateway ragGateway;

    private DocumentIndexConsistencyService service;

    @BeforeEach
    void setUp() {
        service = new DocumentIndexConsistencyService(documentRepository, ragGateway);
    }

    @Test
    void removesIndexesThatNoLongerHaveABusinessRecord() {
        UUID orphanId = UUID.randomUUID();
        when(ragGateway.indexStates()).thenReturn(states(state(orphanId, 3, 3)));
        when(documentRepository.findAll()).thenReturn(List.of());

        service.checkIndexConsistency();

        verify(ragGateway).deleteIndex(orphanId);
    }

    @Test
    void removesIndexesOfFailedDocumentsAndKeepsInFlightOnes() {
        Document failed = document(DocumentStatus.FAILED, null);
        Document parsing = document(DocumentStatus.PARSING, null);
        when(ragGateway.indexStates()).thenReturn(states(
                state(failed.getId(), 2, 2), state(parsing.getId(), 2, 2)));
        when(documentRepository.findAll()).thenReturn(List.of(failed, parsing));
        when(documentRepository.findById(failed.getId())).thenReturn(Optional.of(failed));

        service.checkIndexConsistency();

        verify(ragGateway).deleteIndex(failed.getId());
        verify(ragGateway, never()).deleteIndex(parsing.getId());
    }

    @Test
    void keepsIndexWhenTheDocumentWasReprocessedAfterTheSnapshot() {
        Document failed = document(DocumentStatus.FAILED, null);
        Document ready = document(DocumentStatus.READY, 2);
        when(ragGateway.indexStates()).thenReturn(states(state(failed.getId(), 2, 2)));
        when(documentRepository.findAll()).thenReturn(List.of(failed));
        when(documentRepository.findById(failed.getId())).thenReturn(Optional.of(ready));

        service.checkIndexConsistency();

        verify(ragGateway, never()).deleteIndex(any());
    }

    @Test
    void skipsTheWholeCheckWhenTheIndexStateListIsTruncated() {
        when(ragGateway.indexStates()).thenReturn(new RagIndexStates(
                List.of(state(UUID.randomUUID(), 2, 2)), true));

        service.checkIndexConsistency();

        verify(documentRepository, never()).findAll();
        verify(ragGateway, never()).deleteIndex(any());
    }

    @Test
    void keepsHealthyReadyIndexesAndReportsDriftWithoutDeleting() {
        Document healthy = document(DocumentStatus.READY, 2);
        Document drifted = document(DocumentStatus.READY, 5);
        when(ragGateway.indexStates()).thenReturn(states(
                state(healthy.getId(), 2, 2), state(drifted.getId(), 2, 2)));
        when(documentRepository.findAll()).thenReturn(List.of(healthy, drifted));

        service.checkIndexConsistency();

        verify(ragGateway, never()).deleteIndex(healthy.getId());
        verify(ragGateway, never()).deleteIndex(drifted.getId());
    }

    @Test
    void keepsResidualIndexesWhenRemovalFailsSoTheNextCheckRetries() {
        UUID orphanId = UUID.randomUUID();
        when(ragGateway.indexStates()).thenReturn(states(state(orphanId, 3, 3)));
        when(documentRepository.findAll()).thenReturn(List.of());
        doThrow(new RagServiceException("RAG 服务暂时不可用", false, true, null))
                .when(ragGateway).deleteIndex(orphanId);

        service.checkIndexConsistency();

        verify(ragGateway).deleteIndex(orphanId);
    }

    @Test
    void skipsTheCheckWhenTheIndexStateCannotBeRead() {
        when(ragGateway.indexStates())
                .thenThrow(new RagServiceException("无法连接 RAG 服务", false, true, null));

        service.checkIndexConsistency();

        verify(documentRepository, never()).findAll();
        verify(ragGateway, never()).deleteIndex(any());
    }

    private RagIndexStates states(RagIndexState... states) {
        return new RagIndexStates(List.of(states), false);
    }

    private RagIndexState state(UUID documentId, int chunkCount, int storedChunkCount) {
        return new RagIndexState(documentId, UUID.randomUUID(), 0, "hashing-local-v1", 64,
                chunkCount, storedChunkCount);
    }

    private Document document(DocumentStatus status, Integer chunkCount) {
        UserAccount teacher = new UserAccount("teacher", "教师", "hash", Role.TEACHER);
        ReflectionTestUtils.setField(teacher, "id", UUID.randomUUID());
        Course course = new Course(teacher, "操作系统", "简介");
        ReflectionTestUtils.setField(course, "id", UUID.randomUUID());
        UUID documentId = UUID.randomUUID();
        Document document = new Document(documentId, course, "chapter.pdf",
                course.getId() + "/" + documentId + ".pdf", "application/pdf", 100, "a".repeat(64));
        ReflectionTestUtils.setField(document, "status", status);
        ReflectionTestUtils.setField(document, "chunkCount", chunkCount);
        return document;
    }
}
