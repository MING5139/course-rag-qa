package com.courserag.backend.feedback;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

public record FeedbackRequest(
        @NotNull(message = "评价不能为空") FeedbackRating rating,
        FeedbackReason reason,
        @Size(max = 1000, message = "补充说明最多 1000 字符") String comment
) {
    public String normalizedComment() {
        if (comment == null || comment.isBlank()) {
            return null;
        }
        return comment.trim();
    }
}
