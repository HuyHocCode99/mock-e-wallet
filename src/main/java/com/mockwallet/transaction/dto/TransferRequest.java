package com.mockwallet.transaction.dto;

import com.mockwallet.infrastructure.common.PhoneNumbers;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** HTTP body. The sender is NOT here: it comes from the JWT (prevents IDOR). */
public record TransferRequest(
        @NotBlank
        @Pattern(regexp = PhoneNumbers.REGEX, message = "must be a Vietnamese mobile number")
        String receiverPhone,

        @NotNull
        @DecimalMin(value = "0", inclusive = false)
        @Digits(integer = 15, fraction = 4)   // NUMERIC(19,4)
        BigDecimal amount,

        @Pattern(regexp = "^[A-Z]{3}$", message = "must be a 3-letter ISO currency code")
        String currency,

        @Size(max = 255)
        String description,

        @NotNull
        @Pattern(regexp = "^\\d{6}$", message = "must be exactly 6 digits")
        String pin,

        /** Required only above app.otp.transfer-threshold (403 OTP_REQUIRED otherwise). */
        @Pattern(regexp = "^\\d{6}$", message = "must be exactly 6 digits")
        String otp,

        /** Optional: the fee shown to the user (GET /fees/quote). Different actual fee: 409 FEE_CHANGED. */
        @DecimalMin(value = "0") @Digits(integer = 15, fraction = 4)
        BigDecimal expectedFee) {

    /** Records print every field by default; the PIN must never reach a log line. */
    @Override
    public String toString() {
        return "TransferRequest[receiverPhone=%s, amount=%s, currency=%s, expectedFee=%s, pin=******, otp=%s]"
                .formatted(receiverPhone, amount, currency, expectedFee, otp == null ? "none" : "******");
    }
}
