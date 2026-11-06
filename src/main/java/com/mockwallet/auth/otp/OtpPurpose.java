package com.mockwallet.auth.otp;

/**
 * What an OTP may authorize. A code for one purpose never works for another (the purpose is
 * inside the MAC and in the Redis key).
 */
public enum OtpPurpose {
    /** Bound to receiver + amount. */
    TRANSFER,
    /** Withdrawal to the linked bank, bound to the amount. */
    CASH_OUT
}
