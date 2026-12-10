package com.courserag.backend.conversation;

import java.time.Instant;
import java.util.UUID;

public record ConversationResponse(
        UUID id,
        UUID courseId,
        String title,
        Instant lastQuestionAt,
        Instant createdAt,
        Instant updatedAt
) {
    public static ConversationResponse from(Conversation conversation) {
        return new ConversationResponse(
                conversation.getId(), conversation.getCourse().getId(), conversation.getTitle(),
                conversation.getLastQuestionAt(), conversation.getCreatedAt(), conversation.getUpdatedAt());
    }
}
