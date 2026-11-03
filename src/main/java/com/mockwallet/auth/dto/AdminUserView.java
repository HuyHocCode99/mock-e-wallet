package com.mockwallet.auth.dto;

import java.time.Instant;
import java.util.UUID;

/** Admin listing: full phone/email (admins are allowed to see them); never password or PIN hashes. */
public record AdminUserView(UUID userId, String phone, String email, String fullName, String role, String status,
                            Instant createdAt) {
}
