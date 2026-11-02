package com.mockwallet.infrastructure.security;

import java.util.UUID;

/** Principal stored in the SecurityContext. Built only from a verified JWT. */
public record AuthenticatedUser(UUID userId, String role) {
}
