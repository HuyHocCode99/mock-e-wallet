package com.mockwallet.auth.otp;

import com.mockwallet.infrastructure.common.PhoneNumbers;
import lombok.extern.slf4j.Slf4j;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.time.Duration;

/** Outside "dev" there is no SMS provider yet: the code is NOT logged (it is a secret). */
@Slf4j
@Component
@Profile("!dev")
class NoDeliveryOtpSender implements OtpSender {

    @Override
    public void send(String phone, String code, OtpPurpose purpose, Duration ttl) {
        log.info("OTP {} issued for {} (no SMS provider configured; run with profile dev to see codes)",
                purpose, PhoneNumbers.mask(phone));
    }
}
