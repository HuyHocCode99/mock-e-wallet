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

    /**
     * The text a client may see (ProblemDetail.detail). By default the message itself. An exception
     * whose message carries internal data (amounts, ids) overrides this, so the handler never needs
     * to know concrete module exceptions (it lives in infrastructure, below every module).
     */
    public String publicDetail() {
        return getMessage();
    }
}
