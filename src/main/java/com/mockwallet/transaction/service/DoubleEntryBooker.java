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
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * The one place that moves money between ALREADY LOCKED wallets: the debited wallet pays
 * amount + fee, the credited wallet receives amount, SYSTEM_FEE receives fee; the COMPLETED
 * transactions row (source = debited, destination = credited, fee_amount) and the ledger lines:
 * <pre>
 *   DEBIT  debited wallet   amount + fee
 *   CREDIT credited wallet  amount
 *   CREDIT SYSTEM_FEE       fee            (only when fee > 0: a ledger line is never 0)
 * </pre>
 * SUM(DEBIT) = amount + fee = SUM(CREDIT) by construction. Validation, idempotency, fee
 * calculation, limits and locking (SYSTEM_FEE included when fee > 0) stay with the caller.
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
                 BigDecimal fee, UUID feeWalletId, String currency, UUID initiatedBy, String description) {
        return book(type, debitWalletId, creditWalletId, amount, fee, feeWalletId, currency, initiatedBy, description,
                null, null);
    }

    /** scheduledTransferId/scheduledRunAt: set together for a scheduled run (uq_tx_sched_run, ck_tx_sched_pair). */
    Booking book(TransactionType type, UUID debitWalletId, UUID creditWalletId, BigDecimal amount,
                 BigDecimal fee, UUID feeWalletId, String currency, UUID initiatedBy, String description,
                 UUID scheduledTransferId, Instant scheduledRunAt) {
        if ((scheduledTransferId == null) != (scheduledRunAt == null)) {
            throw new IllegalArgumentException("scheduledTransferId and scheduledRunAt go together");
        }
        if (fee.signum() < 0 || (fee.signum() > 0 && feeWalletId == null)) {
            throw new IllegalArgumentException("A fee needs a non-negative amount and the SYSTEM_FEE wallet");
        }
        BigDecimal total = amount.add(fee);
        BigDecimal debitAfter = walletService.debit(debitWalletId, total);
        BigDecimal creditAfter = walletService.credit(creditWalletId, amount);
        BigDecimal feeAfter = fee.signum() > 0 ? walletService.credit(feeWalletId, fee) : null;

        // Flushed before the ledger: ledger_entries has an FK to transactions that the ORM cannot see.
        Transaction tx = transactionRepository.saveAndFlush(Transaction.builder()
                .type(type)
                .status(TransactionStatus.COMPLETED)
                .amount(amount)
                .feeAmount(fee)
                .currency(currency)
                .sourceWalletId(debitWalletId)
                .destinationWalletId(creditWalletId)
                .initiatedBy(initiatedBy)
                .description(description)
                .scheduledTransferId(scheduledTransferId)
                .scheduledRunAt(scheduledRunAt)
                .completedAt(Instant.now())
                .build());

        List<LedgerLine> lines = new ArrayList<>(3);
        lines.add(new LedgerLine(debitWalletId, currency, EntryDirection.DEBIT, total, debitAfter));
        lines.add(new LedgerLine(creditWalletId, currency, EntryDirection.CREDIT, amount, creditAfter));
        if (feeAfter != null) {
            lines.add(new LedgerLine(feeWalletId, currency, EntryDirection.CREDIT, fee, feeAfter));
        }
        ledgerService.post(tx.getId(), lines);
        return new Booking(tx, debitAfter, creditAfter);
    }
}
