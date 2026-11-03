package com.mockwallet.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** Only USER <-> MERCHANT: ADMIN is never granted through the API (see docs/admin-bootstrap.md). */
public record ChangeRoleRequest(
        @NotNull @Pattern(regexp = "USER|MERCHANT", message = "must be USER or MERCHANT")
        String role) {
}
