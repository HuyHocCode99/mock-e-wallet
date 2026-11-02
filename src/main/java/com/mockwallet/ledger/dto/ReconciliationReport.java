package com.mockwallet.ledger.dto;

import java.time.Instant;
import java.util.List;

/**
 * ok = no issues. isolationLevel and snapshotAt show that every check read the same snapshot
 * (snapshotAt is the transaction start time, identical for all queries).
 */
public record ReconciliationReport(
        boolean ok,
        String isolationLevel,
        Instant snapshotAt,
        long walletsChecked,
        long transactionsChecked,
        long ledgerEntriesChecked,
        List<ReconciliationIssue> issues) {
}
