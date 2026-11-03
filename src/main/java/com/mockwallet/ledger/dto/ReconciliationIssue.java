package com.mockwallet.ledger.dto;

import java.util.UUID;

/**
 * One discrepancy. subjectId is a wallet id or a transaction id depending on the check
 * (null for system-wide checks). expected/actual are plain-string amounts.
 */
public record ReconciliationIssue(Check check, UUID subjectId, String expected, String actual, String detail) {

    public enum Check {
        /** (a) wallets.balance != SUM(CREDIT) - SUM(DEBIT) of its ledger lines */
        WALLET_BALANCE_MISMATCH,
        /** (b) SUM(DEBIT) != SUM(CREDIT) over the whole ledger */
        SYSTEM_UNBALANCED,
        /** (c) a COMPLETED/REVERSED transaction whose own lines do not balance (or are missing) */
        TRANSACTION_UNBALANCED,
        /** (d) a USER wallet below zero */
        NEGATIVE_USER_BALANCE,
        /** (e) balance_after of the wallet's latest ledger line != wallets.balance */
        LAST_BALANCE_AFTER_MISMATCH,
        /** (f) a COMPLETED/REVERSED transaction whose DEBIT total != amount + fee_amount */
        TRANSACTION_TOTAL_MISMATCH
    }
}
