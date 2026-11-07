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
    METHOD_NOT_ALLOWED(HttpStatus.METHOD_NOT_ALLOWED, "HTTP method not supported for this endpoint"),
    UNAUTHORIZED(HttpStatus.UNAUTHORIZED, "Authentication required"),
    INVALID_CREDENTIALS(HttpStatus.UNAUTHORIZED, "Phone number or password is incorrect"),
    TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Access token has expired"),
    TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Access token is invalid"),
    // Refresh tokens: distinct codes so a client knows "refresh again" (TOKEN_EXPIRED) from "log in again" (these).
    REFRESH_TOKEN_INVALID(HttpStatus.UNAUTHORIZED, "Refresh token is invalid or has been revoked: log in again"),
    REFRESH_TOKEN_EXPIRED(HttpStatus.UNAUTHORIZED, "Refresh token has expired: log in again"),
    ACCESS_DENIED(HttpStatus.FORBIDDEN, "Access denied"),
    INTERNAL_ERROR(HttpStatus.INTERNAL_SERVER_ERROR, "Unexpected server error"),
    RESOURCE_BUSY(HttpStatus.CONFLICT, "Resource is busy, please retry"),
    SERVICE_BUSY(HttpStatus.SERVICE_UNAVAILABLE, "Service is busy, please retry shortly"),
    TOO_MANY_ATTEMPTS(HttpStatus.TOO_MANY_REQUESTS, "Too many failed attempts. Try again later."),
    SECURITY_CHECK_UNAVAILABLE(HttpStatus.SERVICE_UNAVAILABLE, "Security check is temporarily unavailable. Try again later."),
    DATA_CONFLICT(HttpStatus.CONFLICT, "Data conflict"),

    // Auth
    PHONE_ALREADY_EXISTS(HttpStatus.CONFLICT, "Phone number is already registered"),
    EMAIL_ALREADY_EXISTS(HttpStatus.CONFLICT, "Email is already registered"),
    ACCOUNT_NOT_ACTIVE(HttpStatus.FORBIDDEN, "Account is not active"),
    INVALID_PIN(HttpStatus.FORBIDDEN, "PIN is incorrect"),        // 403, not 401: the token is still valid
    PIN_NOT_SET(HttpStatus.FORBIDDEN, "Transaction PIN has not been set"),
    WEAK_PIN(HttpStatus.BAD_REQUEST, "PIN is too easy to guess"),

    // Admin
    CANNOT_LOCK_SELF(HttpStatus.UNPROCESSABLE_ENTITY, "Administrators cannot lock their own account"),
    CANNOT_LOCK_ADMIN(HttpStatus.UNPROCESSABLE_ENTITY, "Administrator accounts cannot be locked through the API"),
    SYSTEM_WALLET_PROTECTED(HttpStatus.UNPROCESSABLE_ENTITY, "System wallets cannot be frozen or unfrozen"),
    INVALID_STATE_TRANSITION(HttpStatus.CONFLICT, "This status change is not allowed"),

    // Merchant webhooks
    WEBHOOK_URL_REJECTED(HttpStatus.BAD_REQUEST, "This webhook URL is not allowed"),
    WEBHOOK_LIMIT_REACHED(HttpStatus.UNPROCESSABLE_ENTITY, "Maximum number of webhook endpoints reached"),

    // QR / OTP
    QR_INVALID(HttpStatus.BAD_REQUEST, "QR code is invalid or has been modified"),
    QR_EXPIRED(HttpStatus.BAD_REQUEST, "This QR code has expired: ask the receiver for a new one"),
    OTP_REQUIRED(HttpStatus.FORBIDDEN, "An OTP is required for this amount"),
    OTP_INVALID(HttpStatus.FORBIDDEN, "OTP is incorrect"),
    OTP_EXPIRED(HttpStatus.FORBIDDEN, "No active OTP: request a new one"),
    OTP_ALREADY_USED(HttpStatus.FORBIDDEN, "This OTP has already been used"),

    // Wallet
    WALLET_NOT_FOUND(HttpStatus.NOT_FOUND, "Wallet not found"),
    WALLET_NOT_ACTIVE(HttpStatus.CONFLICT, "Wallet is not active"),
    INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_ENTITY, "Insufficient funds"),

    // Reversal
    TRANSACTION_NOT_REVERSIBLE(HttpStatus.UNPROCESSABLE_ENTITY, "This transaction cannot be reversed"),
    TRANSACTION_ALREADY_REVERSED(HttpStatus.CONFLICT, "Transaction has already been reversed"),
    REVERSAL_INSUFFICIENT_FUNDS(HttpStatus.UNPROCESSABLE_ENTITY, "A wallet does not hold enough funds to be reversed"),

    // Fees and limits
    LIMIT_EXCEEDED(HttpStatus.UNPROCESSABLE_ENTITY, "Transaction limit exceeded"),
    FEE_CHANGED(HttpStatus.CONFLICT, "The fee has changed: review it and confirm again"),

    // Scheduled transfers
    SCHEDULE_LIMIT_REACHED(HttpStatus.UNPROCESSABLE_ENTITY, "Too many active scheduled transfers"),

    // Transfer
    INVALID_TRANSFER(HttpStatus.BAD_REQUEST, "Invalid transfer request"),

    // Idempotency
    IDEMPOTENCY_KEY_REUSED(HttpStatus.CONFLICT,
            "Idempotency key was already used with a different request"),
    IDEMPOTENCY_IN_PROGRESS(HttpStatus.CONFLICT,
            "A request with this idempotency key is still being processed");

    private final HttpStatus httpStatus;
    private final String defaultMessage;
}
