package com.courserag.backend.conversation;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record QuestionRequest(
        @NotBlank @Size(max = 4000) String content
) {
    public String normalizedContent() {
        return content.trim();
    }
}
