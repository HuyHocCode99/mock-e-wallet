package com.mockwallet.transaction.service;

import com.mockwallet.auth.service.PinVerifier;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.dto.TransferResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

/**
 * Orchestrates a user-initiated transfer. Deliberately NOT @Transactional:
 * <ol>
 *   <li>PIN check: BCrypt (~50 ms CPU) with no DB connection held and no wallet row locked;</li>
 *   <li>then {@link TransferService#transferMoney}, which opens the (short) money transaction.</li>
 * </ol>
 * Scheduled transfers (Phase 4) call TransferService directly, without a PIN.
 * Do not add @Transactional here, and do not call this from inside a transaction.
 */
@Service
@RequiredArgsConstructor
public class TransferFacade {

    private final PinVerifier pinVerifier;
    private final TransferService transferService;

    public TransferResult transfer(TransferCommand command, String pin) {
        // Fail loudly instead of silently holding a connection (and later row locks) during BCrypt.
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "TransferFacade must not run inside a transaction");
        pinVerifier.verify(command.senderUserId(), pin);
        return transferService.transferMoney(command);
    }
}
