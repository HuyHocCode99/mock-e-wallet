package com.mockwallet.auth.otp;

import com.mockwallet.infrastructure.common.PhoneNumbers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Mock SMS for local development ONLY: the code appears in the log. Never active outside "dev". */
@Slf4j
@Component
@Profile("dev")
class DevLogOtpSender implements OtpSender {

    @Override
    public void send(String phone, String code, OtpPurpose purpose, Duration ttl) {
        log.warn("[MOCK SMS] to {}: Mock E-Wallet {} code {} (valid {} min). Do not share it.",
                PhoneNumbers.mask(phone), purpose, code, ttl.toMinutes());
    }
}
