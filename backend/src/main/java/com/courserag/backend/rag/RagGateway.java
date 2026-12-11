package com.courserag.backend.rag;

import java.util.UUID;

public interface RagGateway {
    RagIndexResult index(RagIndexCommand command);

    void deleteIndex(UUID documentId);

    RagQaResult answer(RagQaCommand command);

    RagIndexStates indexStates();
}
