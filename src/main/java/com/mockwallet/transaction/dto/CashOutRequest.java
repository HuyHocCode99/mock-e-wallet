package com.mockwallet.transaction.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Simulated withdrawal to a linked bank. Money leaves the wallet: PIN always, OTP above the threshold. */
public record CashOutRequest(
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4)
        BigDecimal amount,

        @Pattern(regexp = "^[A-Z]{3}$", message = "must be a 3-letter ISO currency code")
        String currency,

        @Size(max = 255)
        String description,

        @NotNull @Pattern(regexp = "^\\d{6}$", message = "must be exactly 6 digits")
        String pin,

        /** Required only above app.otp.cash-out-threshold (403 OTP_REQUIRED otherwise). */
        @Pattern(regexp = "^\\d{6}$", message = "must be exactly 6 digits")
        String otp,

        /** Optional: the fee shown to the user (GET /fees/quote). Different actual fee: 409 FEE_CHANGED. */
        @DecimalMin(value = "0") @Digits(integer = 15, fraction = 4)
        BigDecimal expectedFee) {

    /** Never print the PIN. */
    @Override
    public String toString() {
        return "CashOutRequest[amount=%s, currency=%s, expectedFee=%s, pin=******, otp=%s]"
                .formatted(amount, currency, expectedFee, otp == null ? "none" : "******");
    }
}
