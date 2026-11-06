package com.mockwallet.auth.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/**
 * Only USER <-> MERCHANT: ADMIN is never granted through the API (see docs/admin-bootstrap.md).
 * reason is optional and kept in admin_audit_log.
 */
public record ChangeRoleRequest(
        @NotNull @Pattern(regexp = "USER|MERCHANT", message = "must be USER or MERCHANT")
        String role,
        @Size(max = 255)
        String reason) {
}
