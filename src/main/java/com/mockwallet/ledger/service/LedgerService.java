package com.mockwallet.ledger.service;

import java.util.List;
import java.util.UUID;

public interface LedgerService {

    /**
     * Appends the double-entry lines of one transaction. Fails fast in Java if the lines
     * are not balanced; the DB re-checks the same rule at COMMIT (trg_ledger_balanced).
     */
    void post(UUID transactionId, List<LedgerLine> lines);

    /** The lines of a posted transaction (used to build an exact mirror for reversals). */
    List<LedgerLine> linesOf(UUID transactionId);
}
