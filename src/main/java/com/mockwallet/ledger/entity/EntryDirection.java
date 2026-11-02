package com.mockwallet.ledger.entity;

/** Must match ck_ledger_dir. Wallet balance = SUM(CREDIT) - SUM(DEBIT). */
public enum EntryDirection { DEBIT, CREDIT }
