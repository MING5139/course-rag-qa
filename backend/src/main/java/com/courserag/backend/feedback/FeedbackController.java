package com.courserag.backend.feedback;

import com.courserag.backend.auth.AuthenticatedUser;
import com.courserag.backend.common.api.PageResponse;
import com.courserag.backend.common.ratelimit.RateLimiter;
import jakarta.validation.Valid;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

@RestController
@RequestMapping("/api")
public class FeedbackController {
    private final FeedbackService feedbackService;
    private final RateLimiter rateLimiter;

    public FeedbackController(FeedbackService feedbackService, RateLimiter rateLimiter) {
        this.feedbackService = feedbackService;
        this.rateLimiter = rateLimiter;
    }

    @PostMapping("/messages/{messageId}/feedback")
    @PreAuthorize("hasRole('STUDENT')")
    FeedbackResponse submit(@PathVariable UUID messageId,
                            @Valid @RequestBody FeedbackRequest request,
                            @AuthenticationPrincipal AuthenticatedUser user) {
        rateLimiter.checkFeedback(user.id());
        return feedbackService.submit(messageId, request, user);
    }

    @GetMapping("/feedback")
    @PreAuthorize("hasRole('TEACHER')")
    PageResponse<FeedbackRecordResponse> list(
            @RequestParam(required = false) UUID courseId,
            @RequestParam(required = false) FeedbackRating rating,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size,
            @AuthenticationPrincipal AuthenticatedUser user) {
        return feedbackService.listForTeacher(courseId, rating, page, size, user);
    }
}
