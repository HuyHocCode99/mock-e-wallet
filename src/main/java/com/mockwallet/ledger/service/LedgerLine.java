package com.mockwallet.ledger.service;

import com.mockwallet.ledger.entity.EntryDirection;

import java.math.BigDecimal;
import java.util.UUID;

public record LedgerLine(UUID walletId, String currency, EntryDirection direction,
                         BigDecimal amount, BigDecimal balanceAfter) {
}
