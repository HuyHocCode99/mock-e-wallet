package com.mockwallet.transaction.entity;

public enum LimitType {
    /** one transaction: amount <= max_amount */
    PER_TRANSACTION,
    /** calendar day in app.limits.zone: SUM(amount) <= max_amount, COUNT <= max_count */
    DAILY,
    /** calendar month in app.limits.zone */
    MONTHLY
}
