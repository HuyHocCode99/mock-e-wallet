package com.mockwallet.transaction.service;

import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.security.SecretKeys;
import com.mockwallet.transaction.dto.QrPayloadResponse;
import com.mockwallet.transaction.dto.QrVerifyResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.Base64;
import java.util.Optional;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/** Expiry of dynamic payment QRs (QR task follow-up). Pure unit test: fake clock, no Spring. */
class PaymentQrServiceTest {

    private static final String KEY = Base64.getEncoder().encodeToString("k".repeat(32).getBytes());
    private static final String PHONE = "0912345678";
    private static final Instant T0 = Instant.parse("2026-11-06T03:00:00Z");

    private final UUID userId = UUID.randomUUID();
    private final MutableClock clock = new MutableClock(T0);
    private PaymentQrService service;

    @BeforeEach
    void setUp() {
        UserQueryService users = mock(UserQueryService.class);
        when(users.findPhone(userId)).thenReturn(Optional.of(PHONE));
        when(users.findActiveUserIdByPhone(any())).thenReturn(Optional.of(userId));
        service = new PaymentQrService(users, KEY, Duration.ofMinutes(15), clock);
    }

    @Test
    void dynamicQrCarriesSignedExpiryAndIsRefusedAfterIt() {
        QrPayloadResponse qr = service.generate(userId, new BigDecimal("50000"), "Bun bo");
        assertThat(qr.expiresAt()).isEqualTo(T0.plus(Duration.ofMinutes(15)));
        assertThat(qr.payload()).contains("&exp=" + qr.expiresAt().getEpochSecond());

        clock.now = T0.plus(Duration.ofMinutes(14));
        QrVerifyResponse ok = service.verify(qr.payload());
        assertThat(ok.amount()).isEqualTo("50000.0000");
        assertThat(ok.expiresAt()).isEqualTo(qr.expiresAt());

        clock.now = qr.expiresAt();   // the expiry instant itself is already too late
        assertThatThrownBy(() -> service.verify(qr.payload()))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.QR_EXPIRED));
    }

    @Test
    void staticQrNeverExpires() {
        QrPayloadResponse qr = service.generate(userId, null, null);
        assertThat(qr.expiresAt()).isNull();
        assertThat(qr.payload()).doesNotContain("exp=");

        clock.now = T0.plus(Duration.ofDays(3650));
        assertThat(service.verify(qr.payload()).expiresAt()).isNull();
    }

    @Test
    void staticQrSignedBeforeExpiryExistedIsStillValid() {
        // Exactly the original v=1 canonical form (no exp): already printed QRs keep working.
        String sig = SecretKeys.hmacSha256(SecretKeys.require(KEY, "QR_SIGNING_KEY"), "v=1|to=" + PHONE + "|amount=|note=");
        assertThat(service.verify("mockwallet:pay?v=1&to=" + PHONE + "&sig=" + sig).receiverPhone()).isEqualTo(PHONE);
    }

    @Test
    void dynamicQrWithoutExpiryIsTreatedAsExpired() {
        // Authentic (old format, before expiry existed) but no exp: refused as expired, not as forged.
        String sig = SecretKeys.hmacSha256(SecretKeys.require(KEY, "QR_SIGNING_KEY"),
                "v=1|to=" + PHONE + "|amount=10.0000|note=");
        assertThatThrownBy(() -> service.verify("mockwallet:pay?v=1&to=" + PHONE + "&amount=10.0000&sig=" + sig))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.QR_EXPIRED));
    }

    @Test
    void expiryCannotBeEditedOrAddedToAStaticQr() {
        QrPayloadResponse dynamic = service.generate(userId, new BigDecimal("10"), null);
        String later = dynamic.payload().replaceAll("&exp=\\d+", "&exp=" + (dynamic.expiresAt().getEpochSecond() + 3600));
        assertInvalid(later);

        QrPayloadResponse stat = service.generate(userId, null, null);
        assertInvalid(stat.payload().replace("&sig=", "&exp=1999999999&sig="));   // exp without amount
    }

    private void assertInvalid(String payload) {
        assertThatThrownBy(() -> service.verify(payload))
                .isInstanceOfSatisfying(BusinessException.class, e -> assertThat(e.getErrorCode()).isEqualTo(ErrorCode.QR_INVALID));
    }

    private static final class MutableClock extends Clock {
        Instant now;

        MutableClock(Instant now) {
            this.now = now;
        }

        @Override
        public ZoneOffset getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(java.time.ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }
}
