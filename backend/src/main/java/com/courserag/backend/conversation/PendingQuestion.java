package com.courserag.backend.conversation;

import com.courserag.backend.rag.RagHistoryMessage;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record PendingQuestion(
        UUID conversationId,
        UUID courseId,
        UUID userMessageId,
        long userSequenceNo,
        List<RagHistoryMessage> history,
        List<UUID> readyDocumentIds,
        Instant questionStartedAt,
        String previousTitle,
        Instant previousLastQuestionAt
) {
}
