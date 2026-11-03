package com.mockwallet.transaction.exception;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

/** 422 LIMIT_EXCEEDED. The detail names the limit and its ceiling, never the user's balance. */
public class LimitExceededException extends BusinessException {

    public LimitExceededException(String detail) {
        super(ErrorCode.LIMIT_EXCEEDED, detail);
    }
}
