package com.courserag.backend.conversation;

import java.util.UUID;

public interface MessageQuestionProjection {
    UUID getMessageId();

    String getQuestion();
}
