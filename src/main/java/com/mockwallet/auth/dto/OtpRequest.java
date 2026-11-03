package com.mockwallet.auth.dto;

import com.mockwallet.auth.otp.OtpPurpose;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;

import java.math.BigDecimal;

/** For TRANSFER: the exact receiver and amount the code will authorize. */
public record OtpRequest(@NotNull OtpPurpose purpose,
                         String receiverPhone,
                         @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4) BigDecimal amount) {
}
