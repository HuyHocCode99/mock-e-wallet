package com.mockwallet.infrastructure.security;

import lombok.Getter;

@Getter
public class JwtValidationException extends RuntimeException {

    private final JwtErrorType type;

    public JwtValidationException(JwtErrorType type, String message, Throwable cause) {
        super(message, cause);
        this.type = type;
    }
}
