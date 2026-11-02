package com.mockwallet.infrastructure.exception;

import lombok.Getter;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;

@Getter
@RequiredArgsConstructor
public enum ErrorCode {

    // Generic
    VALIDATION_ERROR(HttpStatus.BAD_REQUEST, "Invalid request data"),
    MALFORMED_REQUEST(HttpStatus.BAD_REQUEST, "Malformed request body"),
    MISSING_HEADER(HttpStatus.BAD_REQUEST, "Required header is missing"),
    BUSINESS_ERROR(HttpStatus.UNPROCESSABLE_ENTITY, "Business rule violated"),
    RESOURCE_NOT_FOUND(HttpStatus.NOT_FOUND, "Resource not found"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "Authentication required"),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Access denied"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected server error"),
    RESOURCE_BUSY(HttpStatus.CONFLICT, "Resource is busy, please retry"),
    DATA_CONFLICT(HttpStatus.CONFLICT, "Data conflict"),

    // Wallet
    WALLET_NOT_FOUND(HttpStatus.NOT_FOUND, "Wallet not found"),
    WALLET_NOT_ACTIVE(HttpStatus.UNPROCESSABLE_ENTITY, "Wallet is not active"),
    INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_ENTITY, "Insufficient funds"),

    // Transfer
    INVALID_TRANSFER(HttpStatus.BAD_REQUEST, "Invalid transfer request"),

    // Idempotency
    IDEMPOTENCY_KEY_REUSED(HttpStatus.UNPROCESSABLE_ENTITY,
            "Idempotency key was already used with a different request"),
    IDEMPOTENCY_IN_PROGRESS(HttpStatus.CONFLICT,
            "A request with this idempotency key is still being processed");

    private final HttpStatus httpStatus;
    private final String defaultMessage;
}
