package com.courserag.backend.document;

import com.courserag.backend.auth.AuthenticatedUser;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

import java.util.List;
import java.util.UUID;

@RestController
@PreAuthorize("hasRole('TEACHER')")
public class DocumentController {
    private final DocumentService documentService;

    public DocumentController(DocumentService documentService) {
        this.documentService = documentService;
    }

    @GetMapping("/api/courses/{courseId}/documents")
    List<DocumentResponse> list(@PathVariable UUID courseId, @AuthenticationPrincipal AuthenticatedUser user) {
        return documentService.list(courseId, user);
    }

    @PostMapping("/api/courses/{courseId}/documents")
    @ResponseStatus(HttpStatus.ACCEPTED)
    DocumentResponse upload(@PathVariable UUID courseId, @RequestParam("file") MultipartFile file,
                            @AuthenticationPrincipal AuthenticatedUser user) {
        return documentService.upload(courseId, file, user);
    }

    @PostMapping("/api/documents/{documentId}/reparse")
    @ResponseStatus(HttpStatus.ACCEPTED)
    DocumentResponse reparse(@PathVariable UUID documentId, @AuthenticationPrincipal AuthenticatedUser user) {
        return documentService.reparse(documentId, user);
    }

    @DeleteMapping("/api/documents/{documentId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID documentId, @AuthenticationPrincipal AuthenticatedUser user) {
        documentService.delete(documentId, user);
    }
}
