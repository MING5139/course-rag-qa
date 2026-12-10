package com.courserag.backend.conversation;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.UUID;

public record ConversationRequest(
        @NotNull UUID courseId,
        @Size(max = 200) String title
) {
    public String normalizedTitle() {
        if (title == null || title.isBlank()) {
            return "新会话";
        }
        return title.trim();
    }
}
