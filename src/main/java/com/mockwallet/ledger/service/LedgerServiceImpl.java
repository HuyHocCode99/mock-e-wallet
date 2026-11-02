package com.mockwallet.ledger.service;

import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.entity.LedgerEntry;
import com.mockwallet.ledger.repository.LedgerEntryRepository;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.util.List;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class LedgerServiceImpl implements LedgerService {

    private final LedgerEntryRepository ledgerEntryRepository;

    @Override
    public void post(UUID transactionId, List<LedgerLine> lines) {
        if (transactionId == null || lines == null || lines.size() < 2) {
            throw new IllegalArgumentException("A ledger posting needs a transaction id and at least 2 lines");
        }
        String currency = lines.get(0).currency();
        BigDecimal debit = BigDecimal.ZERO;
        BigDecimal credit = BigDecimal.ZERO;
        for (LedgerLine l : lines) {
            if (l.amount() == null || l.amount().signum() <= 0) {
                throw new IllegalArgumentException("Ledger amount must be > 0");
            }
            if (!currency.equals(l.currency())) {
                throw new IllegalArgumentException("All lines of a posting must share one currency");
            }
            if (l.direction() == EntryDirection.DEBIT) debit = debit.add(l.amount());
            else credit = credit.add(l.amount());
        }
        if (debit.compareTo(credit) != 0) {
            throw new IllegalStateException("Unbalanced posting for %s: debit=%s credit=%s"
                    .formatted(transactionId, debit.toPlainString(), credit.toPlainString()));
        }

        ledgerEntryRepository.saveAll(lines.stream()
                .map(l -> LedgerEntry.builder()
                        .transactionId(transactionId)
                        .walletId(l.walletId())
                        .currency(l.currency())
                        .direction(l.direction())
                        .amount(l.amount())
                        .balanceAfter(l.balanceAfter())
                        .build())
                .toList());
    }

    @Override
    public List<LedgerLine> linesOf(UUID transactionId) {
        return ledgerEntryRepository.findByTransactionId(transactionId).stream()
                .map(e -> new LedgerLine(e.getWalletId(), e.getCurrency(), e.getDirection(), e.getAmount(),
                        e.getBalanceAfter()))
                .toList();
    }
}
