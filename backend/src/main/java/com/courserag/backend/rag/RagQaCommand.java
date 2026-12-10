package com.courserag.backend.rag;

import java.util.List;
import java.util.UUID;

public record RagQaCommand(
        UUID courseId,
        String question,
        List<RagHistoryMessage> history,
        List<UUID> readyDocumentIds
) {
}
