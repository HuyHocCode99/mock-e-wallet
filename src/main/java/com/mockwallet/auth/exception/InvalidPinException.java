package com.mockwallet.auth.exception;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

/** HTTP 403 (wrong or missing PIN, PIN not set) or 400 (weak PIN). Never echoes the PIN. */
public class InvalidPinException extends BusinessException {

    private InvalidPinException(ErrorCode code, String message) {
        super(code, message);
    }

    public static InvalidPinException incorrect() {
        return new InvalidPinException(ErrorCode.INVALID_PIN, ErrorCode.INVALID_PIN.getDefaultMessage());
    }

    public static InvalidPinException currentRequired() {
        return new InvalidPinException(ErrorCode.INVALID_PIN, "Current PIN is required to change the PIN");
    }

    public static InvalidPinException notSet() {
        return new InvalidPinException(ErrorCode.PIN_NOT_SET, ErrorCode.PIN_NOT_SET.getDefaultMessage());
    }

    public static InvalidPinException weak(String reason) {
        return new InvalidPinException(ErrorCode.WEAK_PIN, reason);
    }
}
