package com.courserag.backend.common.ratelimit;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.time.Duration;

@ConfigurationProperties("app.rate-limit")
public class RateLimitProperties {
    private int loginMaxRequests = 10;
    private Duration loginWindow = Duration.ofMinutes(1);
    private int questionMaxRequests = 20;
    private Duration questionWindow = Duration.ofMinutes(1);
    private int feedbackMaxRequests = 30;
    private Duration feedbackWindow = Duration.ofMinutes(1);
    private int maxTrackedKeys = 10_000;
    private long cleanupIntervalMs = 300_000;

    public int getLoginMaxRequests() { return loginMaxRequests; }
    public void setLoginMaxRequests(int loginMaxRequests) { this.loginMaxRequests = loginMaxRequests; }
    public Duration getLoginWindow() { return loginWindow; }
    public void setLoginWindow(Duration loginWindow) { this.loginWindow = loginWindow; }
    public int getQuestionMaxRequests() { return questionMaxRequests; }
    public void setQuestionMaxRequests(int questionMaxRequests) { this.questionMaxRequests = questionMaxRequests; }
    public Duration getQuestionWindow() { return questionWindow; }
    public void setQuestionWindow(Duration questionWindow) { this.questionWindow = questionWindow; }
    public int getFeedbackMaxRequests() { return feedbackMaxRequests; }
    public void setFeedbackMaxRequests(int feedbackMaxRequests) { this.feedbackMaxRequests = feedbackMaxRequests; }
    public Duration getFeedbackWindow() { return feedbackWindow; }
    public void setFeedbackWindow(Duration feedbackWindow) { this.feedbackWindow = feedbackWindow; }
    public int getMaxTrackedKeys() { return maxTrackedKeys; }
    public void setMaxTrackedKeys(int maxTrackedKeys) { this.maxTrackedKeys = maxTrackedKeys; }
    public long getCleanupIntervalMs() { return cleanupIntervalMs; }
    public void setCleanupIntervalMs(long cleanupIntervalMs) { this.cleanupIntervalMs = cleanupIntervalMs; }
}
