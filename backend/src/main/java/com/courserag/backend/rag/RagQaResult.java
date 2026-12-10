package com.courserag.backend.rag;

import com.courserag.backend.conversation.CitationResponse;

import java.util.List;

public record RagQaResult(
        String answer,
        boolean refusal,
        String model,
        List<CitationResponse> citations
) {
}
