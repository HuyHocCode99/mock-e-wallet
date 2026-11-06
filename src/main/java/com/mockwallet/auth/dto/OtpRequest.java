package com.mockwallet.auth.dto;

import com.mockwallet.auth.otp.OtpPurpose;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/** TRANSFER: the exact receiver and amount the code will authorize. CASH_OUT: the exact amount (no receiver). */
public record OtpRequest(@NotNull OtpPurpose purpose,
                         String receiverPhone,
                         @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal amount) {
}
