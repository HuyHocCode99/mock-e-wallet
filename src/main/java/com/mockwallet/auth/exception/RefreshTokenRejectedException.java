package com.mockwallet.auth.exception;

import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;

/**
 * A refresh that must fail AFTER committing a side effect (revoking a reused token's family):
 * RefreshTokenService.rotate is declared noRollbackFor this exception.
 */
public class RefreshTokenRejectedException extends BusinessException {

    public RefreshTokenRejectedException(ErrorCode code) {
        super(code);
    }
}
