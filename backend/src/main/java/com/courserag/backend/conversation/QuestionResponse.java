package com.courserag.backend.conversation;

public record QuestionResponse(
        MessageResponse userMessage,
        MessageResponse assistantMessage
) {
}
