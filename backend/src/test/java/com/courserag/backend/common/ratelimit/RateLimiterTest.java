package com.courserag.backend.common.ratelimit;

import com.courserag.backend.common.api.ApiException;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class RateLimiterTest {

    private final RateLimitProperties properties = new RateLimitProperties();
    private final MutableClock clock = new MutableClock(Instant.parse("2026-12-11T00:00:00Z"));

    @Test
    void rejectsRequestsBeyondTheConfiguredLimit() {
        properties.setLoginMaxRequests(2);
        properties.setLoginWindow(Duration.ofMinutes(1));
        RateLimiter limiter = new RateLimiter(properties, clock);

        limiter.checkLogin("10.0.0.1");
        limiter.checkLogin("10.0.0.1");

        assertThatThrownBy(() -> limiter.checkLogin("10.0.0.1"))
                .isInstanceOfSatisfying(ApiException.class, exception -> {
                    assertThat(exception.getStatus()).isEqualTo(HttpStatus.TOO_MANY_REQUESTS);
                    assertThat(exception.getCode()).isEqualTo("RATE_LIMITED");
                });
    }

    @Test
    void countsEachKeyIndependently() {
        properties.setLoginMaxRequests(1);
        RateLimiter limiter = new RateLimiter(properties, clock);

        limiter.checkLogin("10.0.0.1");

        assertThatCode(() -> limiter.checkLogin("10.0.0.2")).doesNotThrowAnyException();
    }

    @Test
    void allowsRequestsAgainAfterTheWindowExpires() {
        properties.setLoginMaxRequests(1);
        properties.setLoginWindow(Duration.ofMinutes(1));
        RateLimiter limiter = new RateLimiter(properties, clock);

        limiter.checkLogin("10.0.0.1");
        clock.advance(Duration.ofSeconds(59));
        assertThatThrownBy(() -> limiter.checkLogin("10.0.0.1")).isInstanceOf(ApiException.class);

        clock.advance(Duration.ofSeconds(2));
        assertThatCode(() -> limiter.checkLogin("10.0.0.1")).doesNotThrowAnyException();
    }

    @Test
    void limitsQuestionsAndFeedbackPerUser() {
        properties.setQuestionMaxRequests(1);
        properties.setFeedbackMaxRequests(1);
        RateLimiter limiter = new RateLimiter(properties, clock);
        UUID studentId = UUID.randomUUID();
        UUID otherStudentId = UUID.randomUUID();

        limiter.checkQuestion(studentId);
        limiter.checkFeedback(studentId);

        assertThatThrownBy(() -> limiter.checkQuestion(studentId)).isInstanceOf(ApiException.class);
        assertThatThrownBy(() -> limiter.checkFeedback(studentId)).isInstanceOf(ApiException.class);
        assertThatCode(() -> limiter.checkQuestion(otherStudentId)).doesNotThrowAnyException();
    }

    @Test
    void doesNotLimitWhenMaxRequestsIsNotPositive() {
        properties.setLoginMaxRequests(0);
        RateLimiter limiter = new RateLimiter(properties, clock);

        for (int attempt = 0; attempt < 50; attempt++) {
            limiter.checkLogin("10.0.0.1");
        }
    }

    @Test
    void evictsTheOldestBucketInsteadOfGrowingBeyondMaxTrackedKeys() {
        properties.setLoginMaxRequests(1);
        properties.setLoginWindow(Duration.ofMinutes(10));
        properties.setMaxTrackedKeys(2);
        RateLimiter limiter = new RateLimiter(properties, clock);

        limiter.checkLogin("10.0.0.1");
        clock.advance(Duration.ofMinutes(1));
        limiter.checkLogin("10.0.0.2");
        clock.advance(Duration.ofMinutes(1));
        limiter.checkLogin("10.0.0.3");

        assertThat(limiter.trackedKeyCount()).isEqualTo(2);
        assertThatCode(() -> limiter.checkLogin("10.0.0.1")).doesNotThrowAnyException();
        assertThat(limiter.trackedKeyCount()).isEqualTo(2);
    }

    @Test
    void trackedKeysStayBoundedWhenManyDistinctKeysArrive() {
        properties.setLoginWindow(Duration.ofMinutes(10));
        properties.setMaxTrackedKeys(3);
        RateLimiter limiter = new RateLimiter(properties, clock);

        for (int index = 0; index < 25; index++) {
            limiter.checkLogin("10.0.0." + index);
            assertThat(limiter.trackedKeyCount()).isLessThanOrEqualTo(3);
        }
    }

    private static final class MutableClock extends Clock {
        private Instant instant;

        private MutableClock(Instant instant) {
            this.instant = instant;
        }

        private void advance(Duration duration) {
            instant = instant.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return instant;
        }
    }
}
