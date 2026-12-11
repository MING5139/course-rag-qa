package com.courserag.backend.feedback;

import java.time.Instant;
import java.util.UUID;

public record FeedbackRecordResponse(
        UUID id,
        UUID messageId,
        UUID conversationId,
        String conversationTitle,
        String question,
        String answer,
        UUID courseId,
        String courseName,
        String studentName,
        FeedbackRating rating,
        FeedbackReason reason,
        String comment,
        Instant createdAt,
        Instant updatedAt
) {
    public static FeedbackRecordResponse from(AnswerFeedback feedback, String question) {
        var message = feedback.getMessage();
        var conversation = message.getConversation();
        var course = conversation.getCourse();
        return new FeedbackRecordResponse(
                feedback.getId(), message.getId(), conversation.getId(), conversation.getTitle(),
                question != null ? question : conversation.getTitle(),
                message.getContent(), course.getId(), course.getName(), feedback.getStudent().getDisplayName(),
                feedback.getRating(), feedback.getReason(), feedback.getComment(),
                feedback.getCreatedAt(), feedback.getUpdatedAt());
    }
}
