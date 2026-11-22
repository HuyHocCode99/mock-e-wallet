package com.mockwallet.ledger.dto;

import com.fasterxml.jackson.annotation.JsonFormat;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;

/**
 * ok = no issues. isolationLevel and snapshotAt show that every check read the same snapshot
 * (snapshotAt is the transaction start time, identical for all queries).
 * totalDebit / totalCredit: sums over every ledger line in that snapshot (check b compares them).
 */
public record ReconciliationReport(
        boolean ok,
        String isolationLevel,
        Instant snapshotAt,
        long walletsChecked,
        long transactionsChecked,
        long ledgerEntriesChecked,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalDebit,
        @JsonFormat(shape = JsonFormat.Shape.STRING) BigDecimal totalCredit,
        List<ReconciliationIssue> issues) {
}
