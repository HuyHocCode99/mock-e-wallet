package com.mockwallet.transaction.entity;

public enum FeeType {
    /** fee = flat_amount */
    FLAT,
    /** fee = amount x percent_rate */
    PERCENT,
    /** fee = flat_amount + amount x percent_rate */
    FLAT_PLUS_PERCENT
}
