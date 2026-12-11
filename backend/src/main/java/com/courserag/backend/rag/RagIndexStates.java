package com.courserag.backend.rag;

import java.util.List;

public record RagIndexStates(
        List<RagIndexState> states,
        boolean truncated
) {
}
