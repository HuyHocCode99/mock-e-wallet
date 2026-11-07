package com.mockwallet.auth.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** Body of /auth/refresh and /auth/logout. */
public record RefreshRequest(@NotBlank @Size(max = 100) String refreshToken) {

    /** Never print the token. */
    @Override
    public String toString() {
        return "RefreshRequest[refreshToken=******]";
    }
}
