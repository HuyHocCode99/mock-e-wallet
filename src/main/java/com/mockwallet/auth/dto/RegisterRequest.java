package com.mockwallet.auth.dto;

import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * There is deliberately no "role" field: unknown JSON properties are ignored by Jackson,
 * so a client sending "role":"ADMIN" still gets USER.
 */
public record RegisterRequest(

        /** Vietnamese mobile: 0 or +84, then 3/5/7/8/9, then 8 digits. Stored as 0xxxxxxxxx. */
        @NotBlank
        @Pattern(regexp = PHONE_REGEX, message = "must be a Vietnamese mobile number, e.g. 0912345678 or +84912345678")
        String phone,

        /** Min 8 chars with at least one letter and one digit. Max 72: BCrypt ignores bytes past 72. */
        @NotNull
        @Size(min = 8, max = 72)
        @Pattern(regexp = "^(?=.*[A-Za-z])(?=.*\\d).+$", message = "must contain at least one letter and one digit")
        String password,

        @Email
        @Size(max = 255)
        String email,

        @NotBlank
        @Size(max = 150)
        String fullName) {

    public static final String PHONE_REGEX = "^(\\+84|0)[35789]\\d{8}$";
}
