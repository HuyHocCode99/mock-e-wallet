package com.mockwallet.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** currentPin is required only when the user already has a PIN. */
public record SetPinRequest(
        @Pattern(regexp = "^\\d{6}$", message = "must be exactly 6 digits")
        String currentPin,

        @NotNull
        @Pattern(regexp = "^\\d{6}$", message = "must be exactly 6 digits")
        String newPin) {
}
