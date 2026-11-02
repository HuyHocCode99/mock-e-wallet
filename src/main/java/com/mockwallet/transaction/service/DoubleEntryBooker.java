package com.mockwallet.transaction.service;

import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.service.LedgerLine;
import com.mockwallet.ledger.service.LedgerService;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * The one place that moves money between two ALREADY LOCKED wallets:
 * debit + credit, the COMPLETED transactions row (source = debited, destination = credited),
 * and the balanced DEBIT/CREDIT ledger lines. Validation, idempotency and locking stay
 * with the caller (TransferService, CashService).
 */
@Component
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class DoubleEntryBooker {

    private final WalletService walletService;
    private final LedgerService ledgerService;
    private final TransactionRepository transactionRepository;

    record Booking(Transaction transaction, BigDecimal debitBalanceAfter, BigDecimal creditBalanceAfter) {
    }

    Booking book(TransactionType type, UUID debitWalletId, UUID creditWalletId, BigDecimal amount,
                 String currency, UUID initiatedBy, String description) {
        BigDecimal debitAfter = walletService.debit(debitWalletId, amount);
        BigDecimal creditAfter = walletService.credit(creditWalletId, amount);

        // Flushed before the ledger: ledger_entries has an FK to transactions that the ORM cannot see.
        Transaction tx = transactionRepository.saveAndFlush(Transaction.builder()
                .type(type)
                .status(TransactionStatus.COMPLETED)
                .amount(amount)
                .feeAmount(BigDecimal.ZERO)
                .currency(currency)
                .sourceWalletId(debitWalletId)
                .destinationWalletId(creditWalletId)
                .initiatedBy(initiatedBy)
                .description(description)
                .completedAt(Instant.now())
                .build());

        ledgerService.post(tx.getId(), List.of(
                new LedgerLine(debitWalletId, currency, EntryDirection.DEBIT, amount, debitAfter),
                new LedgerLine(creditWalletId, currency, EntryDirection.CREDIT, amount, creditAfter)));
        return new Booking(tx, debitAfter, creditAfter);
    }
}
