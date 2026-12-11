package com.courserag.backend.conversation;

import com.courserag.backend.feedback.FeedbackResponse;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record MessageResponse(
        UUID id,
        UUID conversationId,
        MessageRole role,
        String content,
        List<CitationResponse> citations,
        String model,
        boolean refusal,
        Instant createdAt,
        FeedbackResponse feedback
) {
    public static MessageResponse from(Message message) {
        return from(message, null);
    }

    public static MessageResponse from(Message message, FeedbackResponse feedback) {
        return new MessageResponse(
                message.getId(), message.getConversation().getId(), message.getRole(), message.getContent(),
                message.getCitations(), message.getModel(), message.isRefusal(), message.getCreatedAt(), feedback);
    }
}
