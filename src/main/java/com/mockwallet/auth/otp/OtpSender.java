package com.mockwallet.auth.otp;

import java.time.Duration;

/**
 * Delivery channel. Profile "dev": the code is printed to the log (mock SMS). Otherwise nothing is
 * delivered. A real SMS provider would be one more implementation; OtpService does not change.
 * Called OUTSIDE any database transaction (it is external I/O).
 */
public interface OtpSender {

    void send(String phone, String code, OtpPurpose purpose, Duration ttl);
}
