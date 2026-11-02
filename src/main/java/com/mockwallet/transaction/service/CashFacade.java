package com.mockwallet.transaction.service;

import com.mockwallet.auth.service.PinVerifier;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.CashResult;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.util.Assert;

/** Same pattern as TransferFacade: no @Transactional; PIN (BCrypt) is checked before the money transaction. */
@Service
@RequiredArgsConstructor
public class CashFacade {

    private final PinVerifier pinVerifier;
    private final CashService cashService;

    public CashResult cashIn(CashCommand command) {
        assertNoTransaction();
        return cashService.cashIn(command);
    }

    public CashResult cashOut(CashCommand command, String pin) {
        assertNoTransaction();
        pinVerifier.verify(command.userId(), pin);
        return cashService.cashOut(command);
    }

    private static void assertNoTransaction() {
        Assert.state(!TransactionSynchronizationManager.isActualTransactionActive(),
                "CashFacade must not run inside a transaction");
    }
}
