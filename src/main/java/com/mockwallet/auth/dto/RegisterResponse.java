package com.mockwallet.auth.dto;

import java.time.Instant;
import java.util.UUID;

public record RegisterResponse(
        UUID userId,
        String phone,
        String email,
        String fullName,
        String role,
        UUID walletId,
        String currency,
        Instant createdAt) {
}
