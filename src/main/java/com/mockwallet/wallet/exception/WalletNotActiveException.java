package com.mockwallet.wallet.exception;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

import java.util.UUID;

/** Suggested HTTP: 422 (request is valid, but the wallet's state forbids it). */
public class WalletNotActiveException extends BusinessException {

    public WalletNotActiveException(UUID walletId) {
        super(ErrorCode.WALLET_NOT_ACTIVE, "Wallet is not active: " + walletId);
    }
}
