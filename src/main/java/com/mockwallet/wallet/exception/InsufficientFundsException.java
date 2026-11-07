package com.mockwallet.wallet.exception;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

import java.math.BigDecimal;
import java.util.UUID;

/** Suggested HTTP: 422. The message holds internal amounts: it is logged, clients get {@link #publicDetail()}. */
public class InsufficientFundsException extends BusinessException {

    public InsufficientFundsException(UUID walletId, BigDecimal available, BigDecimal required) {
        super(ErrorCode.INSUFFICIENT_FUNDS,
                "Insufficient funds in wallet %s: available=%s, required=%s"
                        .formatted(walletId, available.toPlainString(), required.toPlainString()));
    }

    /** No balances, no wallet id: only the generic "Insufficient funds". */
    @Override
    public String publicDetail() {
        return getErrorCode().getDefaultMessage();
    }
}
