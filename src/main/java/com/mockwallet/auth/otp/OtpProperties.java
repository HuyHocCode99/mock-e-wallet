package com.mockwallet.auth.otp;

import com.mockwallet.infrastructure.security.SecretKeys;
import org.springframework.boot.context.properties.ConfigurationProperties;

import java.math.BigDecimal;
import java.time.Duration;

@ConfigurationProperties(prefix = "app.otp")
public record OtpProperties(String secret, Duration ttl, BigDecimal transferThreshold, BigDecimal cashOutThreshold,
                            int maxFailures, Duration lock, int maxRequests, Duration requestWindow) {

    public OtpProperties {
        SecretKeys.require(secret, "OTP_SECRET");
        if (ttl == null || ttl.isNegative() || ttl.isZero() || lock == null || requestWindow == null
                || transferThreshold == null || transferThreshold.signum() < 0
                || cashOutThreshold == null || cashOutThreshold.signum() < 0 || maxFailures < 1 || maxRequests < 1) {
            throw new IllegalStateException("Invalid app.otp.* configuration");
        }
    }

    public byte[] secretBytes() {
        return SecretKeys.require(secret, "OTP_SECRET");
    }
}
