package com.courserag.backend.conversation;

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
        Instant createdAt
) {
    public static MessageResponse from(Message message) {
        return new MessageResponse(
                message.getId(), message.getConversation().getId(), message.getRole(), message.getContent(),
                message.getCitations(), message.getModel(), message.isRefusal(), message.getCreatedAt());
    }
}
