package com.mockwallet.infrastructure.outbox;

import org.junit.jupiter.api.Test;

import java.time.Duration;

import static org.assertj.core.api.Assertions.assertThat;

class OutboxBackoffTest {

    private static final Duration BASE = Duration.ofSeconds(2);
    private static final Duration MAX = Duration.ofMinutes(10);

    @Test
    void doublesPerAttemptUpToTheCap() {
        // random 0.5 = jitter factor exactly 1.0
        assertThat(OutboxRelay.backoff(1, BASE, MAX, 0.5)).isEqualTo(Duration.ofSeconds(2));
        assertThat(OutboxRelay.backoff(2, BASE, MAX, 0.5)).isEqualTo(Duration.ofSeconds(4));
        assertThat(OutboxRelay.backoff(5, BASE, MAX, 0.5)).isEqualTo(Duration.ofSeconds(32));
        assertThat(OutboxRelay.backoff(9, BASE, MAX, 0.5)).isEqualTo(Duration.ofSeconds(512));
        assertThat(OutboxRelay.backoff(10, BASE, MAX, 0.5)).isEqualTo(MAX);
        assertThat(OutboxRelay.backoff(1_000, BASE, MAX, 0.5)).isEqualTo(MAX);   // no overflow
    }

    @Test
    void jitterStaysWithinTwentyPercent() {
        assertThat(OutboxRelay.backoff(3, BASE, MAX, 0.0)).isEqualTo(Duration.ofMillis(6_400));
        assertThat(OutboxRelay.backoff(3, BASE, MAX, 0.999_999)).isLessThanOrEqualTo(Duration.ofMillis(9_600));   // rounded to ms
        assertThat(OutboxRelay.backoff(3, BASE, MAX, 0.999_999)).isGreaterThan(Duration.ofMillis(9_590));
    }
}
