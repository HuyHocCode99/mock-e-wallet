package com.mockwallet.auth.dto;

/** Never contains the code. */
public record OtpRequestResponse(String purpose, long expiresInSeconds, String sentTo) {
}
