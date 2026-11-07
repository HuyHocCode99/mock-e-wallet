package com.mockwallet.auth.service;

import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.RetryableBusinessException;
import com.mockwallet.infrastructure.ratelimit.FailureCounter;
import com.mockwallet.infrastructure.ratelimit.RateLimitProperties;
import com.mockwallet.infrastructure.ratelimit.RateLimiterUnavailableException;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** What happens when Redis is down: login fails OPEN, PIN fails CLOSED. */
class AttemptGuardFailurePolicyTest {

    final RateLimitProperties props = new RateLimitProperties(
            new RateLimitProperties.Login(5, 20, Duration.ofMinutes(15)),
            new RateLimitProperties.Pin(5, Duration.ofMinutes(30)));
    final FailureCounter downCounter = mock(FailureCounter.class);

    AttemptGuardFailurePolicyTest() {
        RateLimiterUnavailableException down = new RateLimiterUnavailableException(new RuntimeException("connection refused"));
        when(downCounter.lockedFor(anyString(), anyInt())).thenThrow(down);
        when(downCounter.recordFailure(anyString(), anyInt(), any(), any())).thenThrow(down);
        when(downCounter.attempt(anyString(), anyInt(), any(), any())).thenThrow(down);
    }

    @Test
    void loginFailsOpenWhenRedisIsDown() {
        LoginAttemptGuard guard = new LoginAttemptGuard(downCounter, props);
        assertThatCode(() -> guard.checkAllowed("0912345678", "1.2.3.4")).doesNotThrowAnyException();
        assertThatCode(() -> guard.recordFailure("0912345678", "1.2.3.4")).doesNotThrowAnyException();
    }

    @Test
    void pinFailsClosedWith503WhenRedisIsDown() {
        PinAttemptGuard guard = new PinAttemptGuard(downCounter, props);
        assertThatThrownBy(() -> guard.beginAttempt(UUID.randomUUID()))
                .isInstanceOf(RetryableBusinessException.class)
                .extracting("errorCode").isEqualTo(ErrorCode.SECURITY_CHECK_UNAVAILABLE);
    }
}
