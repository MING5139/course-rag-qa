package com.courserag.backend.common.ratelimit;

import com.courserag.backend.common.api.ApiException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Comparator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class RateLimiter {

    private static final Logger log = LoggerFactory.getLogger(RateLimiter.class);

    private final RateLimitProperties properties;
    private final Clock clock;
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    @Autowired
    public RateLimiter(RateLimitProperties properties) {
        this(properties, Clock.systemUTC());
    }

    RateLimiter(RateLimitProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
    }

    public void checkLogin(String clientAddress) {
        check("login", clientAddress, properties.getLoginMaxRequests(), properties.getLoginWindow());
    }

    public void checkQuestion(UUID userId) {
        check("question", String.valueOf(userId), properties.getQuestionMaxRequests(), properties.getQuestionWindow());
    }

    public void checkFeedback(UUID userId) {
        check("feedback", String.valueOf(userId), properties.getFeedbackMaxRequests(), properties.getFeedbackWindow());
    }

    @Scheduled(fixedDelayString = "${app.rate-limit.cleanup-interval-ms:300000}")
    void pruneExpiredWindows() {
        pruneExpired(clock.instant());
    }

    int trackedKeyCount() {
        return windows.size();
    }

    private void check(String scope, String key, int maxRequests, Duration window) {
        if (maxRequests <= 0 || key == null || key.isBlank()) {
            return;
        }
        Instant now = clock.instant();
        if (windows.size() >= properties.getMaxTrackedKeys()) {
            pruneExpired(now);
            evictOldestWhenFull();
        }
        boolean[] allowed = new boolean[1];
        windows.compute(scope + ":" + key, (bucket, existing) -> {
            if (existing == null || !existing.expiresAt().isAfter(now)) {
                allowed[0] = true;
                return new Window(now.plus(window), 1);
            }
            if (existing.count() >= maxRequests) {
                allowed[0] = false;
                return existing;
            }
            allowed[0] = true;
            return new Window(existing.expiresAt(), existing.count() + 1);
        });
        if (!allowed[0]) {
            log.info("Rate limit exceeded: scope={}, key={}, maxRequests={}, windowSeconds={}",
                    scope, key, maxRequests, window.toSeconds());
            throw ApiException.tooManyRequests("RATE_LIMITED", "请求过于频繁，请稍后再试");
        }
    }

    private void pruneExpired(Instant now) {
        windows.entrySet().removeIf(entry -> !entry.getValue().expiresAt().isAfter(now));
    }

    private void evictOldestWhenFull() {
        if (windows.size() < properties.getMaxTrackedKeys()) {
            return;
        }
        windows.entrySet().stream()
                .min(Map.Entry.comparingByValue(Comparator.comparing(Window::expiresAt)))
                .ifPresent(entry -> {
                    if (windows.remove(entry.getKey(), entry.getValue())) {
                        log.warn("Rate limit bucket evicted to respect max tracked keys: key={}, maxTrackedKeys={}",
                                entry.getKey(), properties.getMaxTrackedKeys());
                    }
                });
    }

    private record Window(Instant expiresAt, int count) {
    }
}
