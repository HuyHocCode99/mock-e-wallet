package com.mockwallet.infrastructure.exception;

import lombok.Getter;

/** Base class for all expected (domain) errors. Unchecked so it rolls back @Transactional. */
@Getter
public class BusinessException extends RuntimeException {

    private final ErrorCode errorCode;

    public BusinessException(ErrorCode errorCode) {
        this(errorCode, errorCode.getDefaultMessage());
    }

    public BusinessException(ErrorCode errorCode, String message) {
        super(message);
        this.errorCode = errorCode;
    }
}
