package com.mockwallet.auth.service;

import java.util.UUID;

/** Module boundary: lets other modules check a user's transaction PIN without touching User. */
public interface PinVerifier {

    /**
     * Returns normally if the PIN is correct.
     * @throws com.mockwallet.auth.exception.InvalidPinException INVALID_PIN or PIN_NOT_SET (403)
     * @throws com.mockwallet.infrastructure.exception.BusinessException ACCOUNT_NOT_ACTIVE
     */
    void verify(UUID userId, String pin);
}
