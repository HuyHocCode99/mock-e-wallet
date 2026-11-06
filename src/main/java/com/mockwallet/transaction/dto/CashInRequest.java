package com.mockwallet.transaction.dto;

import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Digits;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

import java.math.BigDecimal;

/** Simulated top-up from a linked bank. No PIN: the (mock) bank authorizes the debit on its side. */
public record CashInRequest(
        @NotNull @DecimalMin(value = "0", inclusive = false) @Digits(integer = 15, fraction = 4)
        BigDecimal amount,

        @Pattern(regexp = "^[A-Z]{3}$", message = "must be a 3-letter ISO currency code")
        String currency,

        @Size(max = 255)
        String description,

        /** Optional: the fee shown to the user (GET /fees/quote). Different actual fee: 409 FEE_CHANGED. */
        @DecimalMin(value = "0") @Digits(integer = 15, fraction = 4)
        BigDecimal expectedFee) {
}
