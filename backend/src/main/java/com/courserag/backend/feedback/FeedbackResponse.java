package com.courserag.backend.feedback;

import java.time.Instant;
import java.util.UUID;

public record FeedbackResponse(
        UUID messageId,
        FeedbackRating rating,
        FeedbackReason reason,
        String comment,
        Instant createdAt,
        Instant updatedAt
) {
    public static FeedbackResponse from(AnswerFeedback feedback) {
        return new FeedbackResponse(
                feedback.getMessage().getId(), feedback.getRating(), feedback.getReason(),
                feedback.getComment(), feedback.getCreatedAt(), feedback.getUpdatedAt());
    }
}
