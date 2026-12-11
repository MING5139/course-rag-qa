package com.courserag.backend.conversation;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("app.conversations")
public class ConversationProperties {
    private Duration questionTimeout = Duration.ofMinutes(5);

    public Duration getQuestionTimeout() { return questionTimeout; }
    public void setQuestionTimeout(Duration questionTimeout) { this.questionTimeout = questionTimeout; }
}
