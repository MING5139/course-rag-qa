package com.courserag.backend.document;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.ApiException;
import com.courserag.backend.common.security.ResourceAccessService;
import com.courserag.backend.course.Course;
import com.courserag.backend.rag.RagGateway;
import com.courserag.backend.rag.RagServiceException;
import com.courserag.backend.user.Role;
import com.courserag.backend.user.UserAccount;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.core.task.TaskRejectedException;
import org.springframework.http.HttpStatus;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.Instant;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.inOrder;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@ExtendWith(MockitoExtension.class)
class DocumentServiceTest {
    @Mock DocumentRepository documentRepository;
    @Mock ResourceAccessService resourceAccessService;
    @Mock DocumentFileValidator fileValidator;
    @Mock DocumentStorage documentStorage;
    @Mock DocumentProcessingService processingService;
    @Mock RagGateway ragGateway;

    private DocumentProperties properties;
    private DocumentService documentService;
    private UserAccount teacher;
    private AuthenticatedUser principal;
    private Course course;

    @BeforeEach
    void setUp() {
        properties = new DocumentProperties();
        documentService = new DocumentService(documentRepository, resourceAccessService, fileValidator,
                documentStorage, processingService, ragGateway, properties);
        teacher = new UserAccount("teacher", "林老师", "hash", Role.TEACHER);
        ReflectionTestUtils.setField(teacher, "id", UUID.randomUUID());
        principal = AuthenticatedUser.from(teacher);
        course = new Course(teacher, "操作系统", "");
        ReflectionTestUtils.setField(course, "id", UUID.randomUUID());
    }

    @Test
    void uploadStoresRealFileCreatesPendingRecordAndDispatchesVersionZero() {
        UUID courseId = course.getId();
        MockMultipartFile file = new MockMultipartFile("file", "chapter.pdf", "application/pdf", "%PDF".getBytes());
        when(resourceAccessService.requireManagedCourse(courseId, principal)).thenReturn(course);
        when(documentRepository.countByCourseId(courseId)).thenReturn(0L);
        when(fileValidator.validate(file)).thenReturn(new ValidatedDocumentFile("chapter.pdf", "pdf", "application/pdf"));
        when(documentStorage.store(any(), any(), any(), any()))
                .thenAnswer(invocation -> new StoredDocument(courseId + "/" + invocation.getArgument(1) + ".pdf", 4, "a".repeat(64)));
        when(documentRepository.existsByCourseIdAndContentHash(any(), any())).thenReturn(false);
        when(documentRepository.saveAndFlush(any(Document.class))).thenAnswer(invocation -> invocation.getArgument(0));

        DocumentResponse response = documentService.upload(courseId, file, principal);

        assertThat(response.status()).isEqualTo(DocumentStatus.PENDING);
        assertThat(response.originalName()).isEqualTo("chapter.pdf");
        assertThat(response.courseId()).isEqualTo(courseId);
        verify(processingService).processAsync(response.id(), 0);
    }

    @Test
    void duplicateContentReturnsConflictAndRemovesNewStoredFile() {
        UUID courseId = course.getId();
        MockMultipartFile file = new MockMultipartFile("file", "chapter.pdf", "application/pdf", "%PDF".getBytes());
        StoredDocument stored = new StoredDocument(courseId + "/generated.pdf", 4, "a".repeat(64));
        when(resourceAccessService.requireManagedCourse(courseId, principal)).thenReturn(course);
        when(fileValidator.validate(file)).thenReturn(new ValidatedDocumentFile("chapter.pdf", "pdf", "application/pdf"));
        when(documentStorage.store(any(), any(), any(), any())).thenReturn(stored);
        when(documentRepository.existsByCourseIdAndContentHash(courseId, stored.contentHash())).thenReturn(true);

        assertThatThrownBy(() -> documentService.upload(courseId, file, principal))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.CONFLICT);
                    assertThat(exception.getCode()).isEqualTo("DUPLICATE_DOCUMENT");
                });
        verify(documentStorage).delete(stored.storagePath());
        verify(documentRepository, never()).saveAndFlush(any());
    }

    @Test
    void fullProcessingQueueKeepsTheSavedDocumentAndReportsServiceUnavailable() {
        UUID courseId = course.getId();
        MockMultipartFile file = new MockMultipartFile("file", "chapter.pdf", "application/pdf", "%PDF".getBytes());
        when(resourceAccessService.requireManagedCourse(courseId, principal)).thenReturn(course);
        when(documentRepository.countByCourseId(courseId)).thenReturn(0L);
        when(fileValidator.validate(file)).thenReturn(new ValidatedDocumentFile("chapter.pdf", "pdf", "application/pdf"));
        when(documentStorage.store(any(), any(), any(), any()))
                .thenReturn(new StoredDocument(courseId + "/generated.pdf", 4, "a".repeat(64)));
        when(documentRepository.existsByCourseIdAndContentHash(any(), any())).thenReturn(false);
        when(documentRepository.saveAndFlush(any(Document.class))).thenAnswer(invocation -> invocation.getArgument(0));
        doThrow(new TaskRejectedException("queue full")).when(processingService).processAsync(any(), anyLong());

        assertThatThrownBy(() -> documentService.upload(courseId, file, principal))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
                    assertThat(exception.getCode()).isEqualTo("PROCESSING_QUEUE_FULL");
                });
        verify(documentRepository).markStuckFailed(any(), any(), any());
        verify(documentStorage, never()).delete(any());
    }

    @Test
    void storedFileIsRemovedWhenTheBusinessRecordCannotBeSaved() {
        UUID courseId = course.getId();
        MockMultipartFile file = new MockMultipartFile("file", "chapter.pdf", "application/pdf", "%PDF".getBytes());
        StoredDocument stored = new StoredDocument(courseId + "/generated.pdf", 4, "a".repeat(64));
        when(resourceAccessService.requireManagedCourse(courseId, principal)).thenReturn(course);
        when(documentRepository.countByCourseId(courseId)).thenReturn(0L);
        when(fileValidator.validate(file)).thenReturn(new ValidatedDocumentFile("chapter.pdf", "pdf", "application/pdf"));
        when(documentStorage.store(any(), any(), any(), any())).thenReturn(stored);
        when(documentRepository.existsByCourseIdAndContentHash(any(), any())).thenReturn(false);
        when(documentRepository.saveAndFlush(any(Document.class))).thenThrow(new IllegalStateException("写入失败"));

        assertThatThrownBy(() -> documentService.upload(courseId, file, principal))
                .isInstanceOf(IllegalStateException.class);
        verify(documentStorage).delete(stored.storagePath());
        verify(processingService, never()).processAsync(any(), anyLong());
    }

    @Test
    void reparseRejectsPendingDocument() {
        Document document = document(DocumentStatus.PENDING, 0);
        when(resourceAccessService.requireManagedDocument(document.getId(), principal)).thenReturn(document);

        assertThatThrownBy(() -> documentService.reparse(document.getId(), principal))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("INVALID_STATE_TRANSITION"));
        verify(documentRepository, never()).markPendingForReparse(any(), any());
    }

    @Test
    void reparseIncrementsVersionAndDispatchesNewTask() {
        Document document = document(DocumentStatus.FAILED, 2);
        Document pending = document(DocumentStatus.PENDING, 3);
        when(resourceAccessService.requireManagedDocument(document.getId(), principal)).thenReturn(document);
        when(documentRepository.markPendingForReparse(any(), any())).thenReturn(1);
        when(documentRepository.findById(document.getId())).thenReturn(java.util.Optional.of(pending));

        DocumentResponse response = documentService.reparse(document.getId(), principal);

        assertThat(response.status()).isEqualTo(DocumentStatus.PENDING);
        verify(processingService).processAsync(document.getId(), 3);
    }

    @Test
    void ragDeleteFailureKeepsDocumentAndReturnsGatewayTimeout() {
        Document document = document(DocumentStatus.READY, 0);
        when(resourceAccessService.requireManagedDocument(document.getId(), principal)).thenReturn(document);
        org.mockito.Mockito.doThrow(new RagServiceException("RAG 服务响应超时", true, true, null))
                .when(ragGateway).deleteIndex(document.getId());

        assertThatThrownBy(() -> documentService.delete(document.getId(), principal))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.GATEWAY_TIMEOUT);
                    assertThat(exception.getCode()).isEqualTo("UPSTREAM_TIMEOUT");
                });
        verify(documentStorage, never()).delete(any());
        verify(documentRepository, never()).delete(any());
    }

    @Test
    void fileDeleteFailureLeavesRetryableFailedRecord() {
        Document document = document(DocumentStatus.READY, 0);
        when(resourceAccessService.requireManagedDocument(document.getId(), principal)).thenReturn(document);
        org.mockito.Mockito.doThrow(ApiException.internal("FILE_DELETE_FAILED", "原始文件清理失败，请重试删除"))
                .when(documentStorage).delete(document.getStoragePath());

        assertThatThrownBy(() -> documentService.delete(document.getId(), principal))
                .isInstanceOfSatisfying(ApiException.class, exception ->
                        assertThat(exception.getCode()).isEqualTo("FILE_DELETE_FAILED"));
        verify(documentRepository).markDeletionFailed(any(), any(), any());
        verify(documentRepository, never()).delete(any());
    }

    @Test
    void successfulDeleteUsesIndexThenFileThenBusinessRecordOrder() {
        Document document = document(DocumentStatus.FAILED, 0);
        when(resourceAccessService.requireManagedDocument(document.getId(), principal)).thenReturn(document);

        documentService.delete(document.getId(), principal);

        var order = inOrder(ragGateway, documentStorage, documentRepository);
        order.verify(ragGateway).deleteIndex(document.getId());
        order.verify(documentStorage).delete(document.getStoragePath());
        order.verify(documentRepository).delete(document);
        order.verify(documentRepository).flush();
    }

    private Document document(DocumentStatus status, long version) {
        UUID id = UUID.randomUUID();
        Document document = new Document(id, course, "chapter.pdf", course.getId() + "/" + id + ".pdf",
                "application/pdf", 100, "a".repeat(64));
        ReflectionTestUtils.setField(document, "status", status);
        ReflectionTestUtils.setField(document, "processingVersion", version);
        ReflectionTestUtils.setField(document, "createdAt", Instant.now());
        ReflectionTestUtils.setField(document, "updatedAt", Instant.now());
        return document;
    }
}
