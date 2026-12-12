package com.courserag.backend.conversation;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.ratelimit.RateLimiter;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/conversations")
public class ConversationController {
    private final ConversationService conversationService;
    private final RateLimiter rateLimiter;

    public ConversationController(ConversationService conversationService, RateLimiter rateLimiter) {
        this.conversationService = conversationService;
        this.rateLimiter = rateLimiter;
    }

    @GetMapping
    List<ConversationResponse> list(@RequestParam UUID courseId,
                                    @AuthenticationPrincipal AuthenticatedUser user) {
        return conversationService.list(courseId, user);
    }

    @PostMapping
    @PreAuthorize("hasRole('STUDENT')")
    @ResponseStatus(HttpStatus.CREATED)
    ConversationResponse create(@Valid @RequestBody ConversationRequest request,
                                @AuthenticationPrincipal AuthenticatedUser user) {
        return conversationService.create(request, user);
    }

    @GetMapping("/{conversationId}/messages")
    List<MessageResponse> messages(@PathVariable UUID conversationId,
                                   @AuthenticationPrincipal AuthenticatedUser user) {
        return conversationService.messages(conversationId, user);
    }

    @DeleteMapping("/{conversationId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@PathVariable UUID conversationId,
                @AuthenticationPrincipal AuthenticatedUser user) {
        conversationService.delete(conversationId, user);
    }

    @PostMapping("/{conversationId}/questions")
    @PreAuthorize("hasRole('STUDENT')")
    QuestionResponse ask(@PathVariable UUID conversationId,
                         @Valid @RequestBody QuestionRequest request,
                         @AuthenticationPrincipal AuthenticatedUser user) {
        rateLimiter.checkQuestion(user.id());
        return conversationService.ask(conversationId, request, user);
    }
}
