package com.mockwallet.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Only presence/size checks: the phone format is not validated here, so a bad format gets the same generic answer. */
public record LoginRequest(
        @NotBlank @Size(max = 20) String phone,
        @NotBlank @Size(max = 72) String password) {
}
