package com.mockwallet.wallet.exception;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

import java.util.UUID;

/**
 * Suggested HTTP: 422. The message is logged (GlobalExceptionHandler), so it carries the wallet id
 * only, never the balance or the amount; clients get {@link #publicDetail()} (no wallet id either).
 */
public class InsufficientFundsException extends BusinessException {

    public InsufficientFundsException(UUID walletId) {
        super(ErrorCode.INSUFFICIENT_FUNDS, "Insufficient funds in wallet " + walletId);
    }

    /** No balances, no wallet id: only the generic "Insufficient funds". */
    @Override
    public String publicDetail() {
        return getErrorCode().getDefaultMessage();
    }
}
