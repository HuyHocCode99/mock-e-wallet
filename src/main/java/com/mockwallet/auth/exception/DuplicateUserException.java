package com.mockwallet.auth.exception;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

/** Suggested HTTP: 409. */
public class DuplicateUserException extends BusinessException {

    private DuplicateUserException(ErrorCode code) {
        super(code);
    }

    public static DuplicateUserException phone() {
        return new DuplicateUserException(ErrorCode.PHONE_ALREADY_EXISTS);
    }

    public static DuplicateUserException email() {
        return new DuplicateUserException(ErrorCode.EMAIL_ALREADY_EXISTS);
    }
}
