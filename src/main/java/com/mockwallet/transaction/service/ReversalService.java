package com.mockwallet.transaction.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.audit.AdminAuditService;
import com.mockwallet.infrastructure.audit.AuditActions;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.infrastructure.idempotency.StoredResponse;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.service.LedgerLine;
import com.mockwallet.ledger.service.LedgerService;
import com.mockwallet.transaction.dto.ReversalResponse;
import com.mockwallet.transaction.dto.ReversalResult;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.entity.WalletStatus;
import com.mockwallet.wallet.exception.WalletNotActiveException;
import com.mockwallet.wallet.service.WalletService;
import com.mockwallet.wallet.service.WalletSnapshot;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.*;

/**
 * Admin reversal. The original transaction and its ledger lines are NEVER changed (except
 * status COMPLETED -> REVERSED); a new REVERSAL transaction mirrors every original line with
 * the opposite direction. Mirroring every line (not just "amount from A back to B") keeps it
 * correct once fees add a third line (Task 18).
 * <p>
 * Lock order: the original transaction row first (serializes two admins on the same
 * transaction), then all wallets via lockInOrder (global UUID order). Transfers never lock
 * transaction rows, so no lock cycle is possible.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class ReversalService {

    static final int RESPONSE_STATUS_CREATED = 201;
    private static final Set<TransactionType> REVERSIBLE =
            EnumSet.of(TransactionType.TRANSFER, TransactionType.CASH_IN, TransactionType.CASH_OUT);
    private static final int MAX_KEY_LENGTH = 128;

    private final IdempotencyService idempotencyService;
    private final UserQueryService userQueryService;
    private final WalletService walletService;
    private final LedgerService ledgerService;
    private final TransactionEvents events;
    private final TransactionRepository transactionRepository;
    private final ObjectMapper objectMapper;
    private final AdminAuditService audit;

    @Transactional(rollbackFor = Exception.class)
    public ReversalResult reverse(UUID adminId, UUID originalId, String reason, String idempotencyKey) {
        if (idempotencyKey == null || idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "X-Idempotency-Key must be 1-128 characters");
        }
        if (reason == null || reason.isBlank() || reason.length() > 255) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Reason is required (max 255 characters)");
        }
        String cleanReason = reason.trim();

        // The JWT may be up to 15 min old: re-check the ADMIN role in the database before moving money.
        if (!userQueryService.isActiveAdmin(adminId)) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED);
        }

        // Idempotency first (a retry returns the stored answer, nothing is locked).
        String requestHash = RequestHasher.sha256Hex(String.join("|", "REVERSAL", originalId.toString(), cleanReason));
        Optional<StoredResponse> stored = idempotencyService.claim(adminId, idempotencyKey, requestHash);
        if (stored.isPresent()) {
            return replay(stored.get());
        }

        // 1. Lock the original transaction row. A second admin waits here, then sees REVERSED.
        Transaction original = transactionRepository.findByIdForUpdate(originalId)
                .orElseThrow(() -> new NotFoundException("Transaction not found"));
        if (!REVERSIBLE.contains(original.getType())) {
            throw new BusinessException(ErrorCode.TRANSACTION_NOT_REVERSIBLE,
                    "Only TRANSFER, CASH_IN and CASH_OUT can be reversed");
        }
        if (original.getStatus() == TransactionStatus.REVERSED) {
            throw new BusinessException(ErrorCode.TRANSACTION_ALREADY_REVERSED);
        }
        if (original.getStatus() != TransactionStatus.COMPLETED) {
            throw new BusinessException(ErrorCode.TRANSACTION_NOT_REVERSIBLE, "Only COMPLETED transactions can be reversed");
        }

        // 2. Mirror every original ledger line with the opposite direction: 2 lines, or 3 when a
        //    fee was charged (DEBIT SYSTEM_FEE refunds it). SYSTEM_FEE is then locked with the rest.
        List<LedgerLine> originalLines = ledgerService.linesOf(originalId);
        if (originalLines.size() < 2) {
            throw new IllegalStateException("Transaction " + originalId + " has no complete ledger posting");
        }

        // 3. Lock every wallet involved, in the global order.
        Map<UUID, WalletSnapshot> locked = walletService.lockInOrder(
                originalLines.stream().map(LedgerLine::walletId).toList());

        // 3b. Wallet status, checked on the LOCKED rows. CLOSED wallets never move money.
        //     FROZEN is allowed on purpose: freezing a fraudster's wallet and then reversing the
        //     fraudulent transfers out of it is the normal fraud workflow.
        for (WalletSnapshot w : locked.values()) {
            if (w.status() == WalletStatus.CLOSED) {
                throw new WalletNotActiveException(w.id());
            }
        }

        // 4. Refuse (never go negative) if a USER wallet no longer holds what it received.
        Map<UUID, BigDecimal> netChange = new HashMap<>();
        for (LedgerLine l : originalLines) {
            BigDecimal signed = l.direction() == EntryDirection.CREDIT ? l.amount().negate() : l.amount();
            netChange.merge(l.walletId(), signed, BigDecimal::add);
        }
        for (Map.Entry<UUID, BigDecimal> e : netChange.entrySet()) {
            WalletSnapshot w = locked.get(e.getKey());
            BigDecimal after = w.balance().add(e.getValue());
            if (w.userId() != null && after.signum() < 0) {
                // Amounts go to the log only: an API detail never carries a balance (Task 20, F6).
                log.warn("Reversal of {} refused: wallet {} holds {} but needs {}", originalId, w.id(),
                        w.balance().toPlainString(), e.getValue().negate().toPlainString());
                throw new BusinessException(ErrorCode.REVERSAL_INSUFFICIENT_FUNDS,
                        "Wallet " + w.id() + " no longer holds the money this transaction gave it");
            }
        }

        // 5. Move the money line by line (balance_after per line).
        List<LedgerLine> reversedLines = new ArrayList<>();
        for (LedgerLine l : originalLines) {
            EntryDirection opposite = l.direction() == EntryDirection.DEBIT ? EntryDirection.CREDIT : EntryDirection.DEBIT;
            BigDecimal balanceAfter = opposite == EntryDirection.DEBIT
                    ? walletService.debit(l.walletId(), l.amount())
                    : walletService.credit(l.walletId(), l.amount());
            reversedLines.add(new LedgerLine(l.walletId(), l.currency(), opposite, l.amount(), balanceAfter));
        }

        // 6. The REVERSAL transaction (ck_tx_reversal: type REVERSAL <=> reversal_of_id set).
        //    Same source/destination rule as everywhere: source = debited side, so they swap.
        Instant now = Instant.now();
        Transaction reversal = transactionRepository.saveAndFlush(Transaction.builder()
                .type(TransactionType.REVERSAL)
                .status(TransactionStatus.COMPLETED)
                .amount(original.getAmount())
                .feeAmount(original.getFeeAmount())   // the fee is refunded too (mirrored SYSTEM_FEE line)
                .currency(original.getCurrency())
                .sourceWalletId(original.getDestinationWalletId())
                .destinationWalletId(original.getSourceWalletId())
                .initiatedBy(adminId)                 // audit: who
                .reversalOfId(originalId)             // audit: what
                .description(cleanReason)             // audit: why
                .completedAt(now)                     // audit: when
                .build());
        ledgerService.post(reversal.getId(), reversedLines);

        // 7. The only change ever made to the original: its status.
        original.setStatus(TransactionStatus.REVERSED);

        // 8. Outbox event in THIS transaction: every USER whose wallet moved is notified.
        List<TransactionEvents.Recipient> recipients = new ArrayList<>();
        for (LedgerLine l : reversedLines) {
            UUID owner = locked.get(l.walletId()).userId();   // null = SYSTEM wallet
            if (owner != null) {
                recipients.add(new TransactionEvents.Recipient(owner, l.direction() == EntryDirection.CREDIT
                        ? TransactionEvents.Direction.IN : TransactionEvents.Direction.OUT));
            }
        }
        events.completed(reversal, recipients);

        // 8b. Same trail as every other admin action (the REVERSAL row itself also records who/why).
        audit.record(adminId, AuditActions.TRANSACTION_REVERSE, AuditActions.TARGET_TRANSACTION, originalId, cleanReason,
                Map.of("reversalId", reversal.getId().toString(), "amount", original.getAmount().toPlainString(),
                        "currency", original.getCurrency()));

        ReversalResponse response = new ReversalResponse(reversal.getId(), originalId,
                TransactionStatus.REVERSED.name(), original.getAmount(), original.getCurrency(), cleanReason, adminId, now);
        JsonNode body = objectMapper.valueToTree(ApiResponse.success("Transaction reversed", response));
        idempotencyService.complete(adminId, idempotencyKey, reversal.getId(), RESPONSE_STATUS_CREATED, body);
        return new ReversalResult(RESPONSE_STATUS_CREATED, body, false, response);
    }

    private ReversalResult replay(StoredResponse stored) {
        try {
            ReversalResponse response = objectMapper.treeToValue(stored.body().get("data"), ReversalResponse.class);
            return new ReversalResult(stored.status(), stored.body(), true, response);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new IllegalStateException("Stored idempotent response is unreadable", e);
        }
    }
}
