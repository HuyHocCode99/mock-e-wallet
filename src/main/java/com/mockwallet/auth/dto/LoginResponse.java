package com.mockwallet.auth.dto;

import java.time.Instant;

public record LoginResponse(String accessToken, String tokenType, long expiresIn, Instant expiresAt) {
}
