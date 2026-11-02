package com.mockwallet.transaction.exception;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

/** Suggested HTTP: 400 (bad input, self-transfer, unknown/inactive receiver). */
public class InvalidTransferException extends BusinessException {

    public InvalidTransferException(String message) {
        super(ErrorCode.INVALID_TRANSFER, message);
    }
}
