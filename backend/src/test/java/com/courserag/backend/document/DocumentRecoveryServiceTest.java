package com.courserag.backend.document;

import com.courserag.backend.course.Course;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentRecoveryServiceTest {
    @Mock DocumentRepository documentRepository;
    @Mock DocumentProcessingService processingService;

    private final DocumentProperties properties = new DocumentProperties();
    private DocumentRecoveryService recoveryService;

    @BeforeEach
    void setUp() {
        properties.setStaleAfter(Duration.ofMinutes(15));
        properties.setMaxRecoveryAttempts(3);
        recoveryService = new DocumentRecoveryService(documentRepository, processingService, properties);
    }

    @Test
    void interruptedDocumentIsRequeuedWithTheNextProcessingVersion() {
        Document document = document(DocumentStatus.PARSING, 1, 2);
        when(documentRepository.findByStatusInAndUpdatedAtBefore(any(), any())).thenReturn(List.of(document));
        when(documentRepository.markPendingForRecovery(eq(document.getId()), any())).thenReturn(1);

        recoveryService.recover(Instant.now());

        verify(documentRepository).findByStatusInAndUpdatedAtBefore(
                eq(List.of(DocumentStatus.PENDING, DocumentStatus.PARSING)), any());
        verify(processingService).processAsync(document.getId(), 3);
        verify(documentRepository, never()).markStuckFailed(any(), any(), any());
    }

    @Test
    void documentThatExceededRecoveryAttemptsIsMarkedFailed() {
        Document document = document(DocumentStatus.PENDING, 3, 0);
        when(documentRepository.findByStatusInAndUpdatedAtBefore(any(), any())).thenReturn(List.of(document));

        recoveryService.recover(Instant.now());

        verify(documentRepository).markStuckFailed(eq(document.getId()), any(), any());
        verify(documentRepository, never()).markPendingForRecovery(any(), any());
        verify(processingService, never()).processAsync(any(), anyLong());
    }

    @Test
    void documentThatChangedStateIsNotRequeued() {
        Document document = document(DocumentStatus.PARSING, 0, 1);
        when(documentRepository.findByStatusInAndUpdatedAtBefore(any(), any())).thenReturn(List.of(document));
        when(documentRepository.markPendingForRecovery(eq(document.getId()), any())).thenReturn(0);

        recoveryService.recover(Instant.now());

        verify(processingService, never()).processAsync(any(), anyLong());
    }

    @Test
    void rejectedSubmissionDoesNotStopTheRemainingDocuments() {
        Document first = document(DocumentStatus.PARSING, 1, 2);
        Document second = document(DocumentStatus.PENDING, 0, 0);
        when(documentRepository.findByStatusInAndUpdatedAtBefore(any(), any()))
                .thenReturn(List.of(first, second));
        when(documentRepository.markPendingForRecovery(any(), any())).thenReturn(1);
        doThrow(new TaskRejectedException("queue is full"))
                .when(processingService).processAsync(eq(first.getId()), anyLong());

        recoveryService.recover(Instant.now());

        verify(processingService).processAsync(second.getId(), 1);
    }

    @Test
    void scheduledSweepOnlyConsidersDocumentsOlderThanTheStaleThreshold() {        when(documentRepository.findByStatusInAndUpdatedAtBefore(any(), any())).thenReturn(List.of());

        recoveryService.recoverStaleDocuments();

        ArgumentCaptor<Instant> staleBefore = ArgumentCaptor.forClass(Instant.class);
        verify(documentRepository).findByStatusInAndUpdatedAtBefore(any(), staleBefore.capture());
        assertThat(staleBefore.getValue())
                .isBetween(Instant.now().minus(properties.getStaleAfter()).minusSeconds(5),
                        Instant.now().minus(properties.getStaleAfter()));
    }

    private Document document(DocumentStatus status, int retryCount, long processingVersion) {
        UserAccount teacher = new UserAccount("teacher", "教师", "hash", Role.TEACHER);
        ReflectionTestUtils.setField(teacher, "id", UUID.randomUUID());
        Course course = new Course(teacher, "操作系统", "简介");
        ReflectionTestUtils.setField(course, "id", UUID.randomUUID());
        UUID documentId = UUID.randomUUID();
        Document document = new Document(documentId, course, "chapter.pdf",
                course.getId() + "/" + documentId + ".pdf", "application/pdf", 100, "a".repeat(64));
        ReflectionTestUtils.setField(document, "status", status);
        ReflectionTestUtils.setField(document, "retryCount", retryCount);
        ReflectionTestUtils.setField(document, "processingVersion", processingVersion);
        return document;
    }
}
