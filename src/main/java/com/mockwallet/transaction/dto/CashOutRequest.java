package com.mockwallet.transaction.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Simulated withdrawal to a linked bank. Money leaves the wallet, so the PIN is required. */
public record CashOutRequest(
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4)
        BigDecimal amount,

        @Pattern(regexp = "^[A-Z]{3}$", message = "must be a 3-letter ISO currency code")
        String currency,

        @Size(max = 255)
        String description,

        @NotNull @Pattern(regexp = "^\\d{6}$", message = "must be exactly 6 digits")
        String pin) {

    /** Never print the PIN. */
    @Override
    public String toString() {
        return "CashOutRequest[amount=%s, currency=%s, pin=******]".formatted(amount, currency);
    }
}
