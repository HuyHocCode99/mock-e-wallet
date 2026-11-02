package com.mockwallet.transaction.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.infrastructure.idempotency.StoredResponse;
import com.mockwallet.ledger.entity.EntryDirection;
import com.mockwallet.ledger.service.LedgerLine;
import com.mockwallet.ledger.service.LedgerService;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.dto.TransferResponse;
import com.mockwallet.transaction.dto.TransferResult;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.exception.InvalidTransferException;
import com.mockwallet.transaction.repository.TransactionRepository;
import com.mockwallet.wallet.exception.InsufficientFundsException;
import com.mockwallet.wallet.exception.WalletNotActiveException;
import com.mockwallet.wallet.service.WalletService;
import com.mockwallet.wallet.service.WalletSnapshot;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * P2P transfer. Everything below runs in ONE database transaction: the idempotency key,
 * both balance changes, the transaction row and the ledger lines commit or roll back together.
 * Nothing in here may call external systems (HTTP, mail, RabbitMQ): use the outbox (Phase 4).
 */
@Service
@RequiredArgsConstructor
public class TransferService {

    static final int MONEY_SCALE = 4;
    private static final int MAX_INTEGER_DIGITS = 15;           // NUMERIC(19,4)
    private static final int MAX_KEY_LENGTH = 128;              // idempotency_keys.idempotency_key
    private static final int MAX_DESCRIPTION_LENGTH = 255;      // transactions.description
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");
    static final int RESPONSE_STATUS_CREATED = 201;
    static final String SUCCESS_MESSAGE = "Transfer completed";

    private final IdempotencyService idempotencyService;
    private final UserQueryService userQueryService;
    private final WalletService walletService;
    private final LedgerService ledgerService;
    private final TransactionRepository transactionRepository;
    private final ObjectMapper objectMapper;

    /*
     * READ_COMMITTED (default) is enough: every value we decide on (balance, status) is read
     * AFTER SELECT ... FOR UPDATE, which returns the latest committed row and blocks other
     * writers until we commit.
     */
    @Transactional(rollbackFor = Exception.class)
    public TransferResult transferMoney(TransferCommand cmd) {
        // 1. Validate input (no DB access)
        Objects.requireNonNull(cmd, "command");
        Objects.requireNonNull(cmd.senderUserId(), "senderUserId must come from the JWT");
        BigDecimal amount = validateAmount(cmd.amount());
        String currency = validateCurrency(cmd.currency());
        String receiverPhone = validatePhone(cmd.receiverPhone());
        String key = validateKey(cmd.idempotencyKey());
        String description = validateDescription(cmd.description());
        UUID senderId = cmd.senderUserId();

        // 2. Request hash over the canonical payload
        String requestHash = RequestHasher.sha256Hex(String.join("|",
                senderId.toString(), receiverPhone, amount.toPlainString(), currency));

        // 3. Idempotency, before anything else
        Optional<StoredResponse> stored = idempotencyService.claim(senderId, key, requestHash);
        if (stored.isPresent()) {
            return replay(stored.get());
        }

        // 4. Resolve parties and wallet IDS only (no unlocked Wallet entity in this transaction)
        if (!userQueryService.isActive(senderId)) {
            throw new InvalidTransferException("Sender account is not active");
        }
        UUID receiverId = userQueryService.findActiveUserIdByPhone(receiverPhone)
                .orElseThrow(() -> new InvalidTransferException("Receiver not found or not active"));

        // 5. No self-transfer (one wallet per user per currency, so same user = same wallet)
        if (receiverId.equals(senderId)) {
            throw new InvalidTransferException("Cannot transfer to yourself");
        }
        UUID sourceWalletId = walletService.getWalletId(senderId, currency);
        UUID destinationWalletId = walletService.getWalletId(receiverId, currency);

        // 6. Lock both wallets in global UUID order (deadlock-free for A->B vs B->A)
        Map<UUID, WalletSnapshot> locked =
                walletService.lockInOrder(List.of(sourceWalletId, destinationWalletId));
        WalletSnapshot source = locked.get(sourceWalletId);
        WalletSnapshot destination = locked.get(destinationWalletId);

        // 7. Re-check everything on the locked rows
        if (!senderId.equals(source.userId())) {
            throw new InvalidTransferException("Source wallet does not belong to sender");
        }
        if (!source.isActive()) {
            throw new WalletNotActiveException(source.id());
        }
        if (!destination.isActive()) {
            throw new WalletNotActiveException(destination.id());
        }
        if (!currency.equals(source.currency()) || !currency.equals(destination.currency())) {
            throw new InvalidTransferException("Currency mismatch");
        }
        if (source.balance().compareTo(amount) < 0) {
            throw new InsufficientFundsException(source.id(), source.balance(), amount);
        }

        // 8. Move the money on the locked entities
        BigDecimal sourceBalanceAfter = walletService.debit(sourceWalletId, amount);
        BigDecimal destinationBalanceAfter = walletService.credit(destinationWalletId, amount);

        // 9. Transaction row. Flushed now: ledger_entries has an FK to transactions, and
        //    Hibernate cannot see that dependency because the link is a plain UUID column.
        Instant now = Instant.now();
        Transaction tx = transactionRepository.saveAndFlush(Transaction.builder()
                .type(TransactionType.TRANSFER)
                .status(TransactionStatus.COMPLETED)
                .amount(amount)
                .feeAmount(BigDecimal.ZERO)
                .currency(currency)
                .sourceWalletId(sourceWalletId)
                .destinationWalletId(destinationWalletId)
                .initiatedBy(senderId)
                .description(description)
                .completedAt(now)
                .build());

        // 10. Double-entry lines
        ledgerService.post(tx.getId(), List.of(
                new LedgerLine(sourceWalletId, currency, EntryDirection.DEBIT, amount, sourceBalanceAfter),
                new LedgerLine(destinationWalletId, currency, EntryDirection.CREDIT, amount, destinationBalanceAfter)));

        // 11. Store the exact HTTP status + body for retries, 12. return them
        TransferResponse response = new TransferResponse(
                tx.getId(), TransactionStatus.COMPLETED.name(), amount, BigDecimal.ZERO.setScale(MONEY_SCALE),
                currency, receiverPhone, sourceBalanceAfter, description, now);
        JsonNode body = objectMapper.valueToTree(ApiResponse.success(SUCCESS_MESSAGE, response));
        idempotencyService.complete(senderId, key, tx.getId(), RESPONSE_STATUS_CREATED, body);
        return new TransferResult(RESPONSE_STATUS_CREATED, body, false, response);
    }

    /** Same status and body as the first call; nothing is processed again. */
    private TransferResult replay(StoredResponse stored) {
        try {
            TransferResponse response = objectMapper.treeToValue(stored.body().get("data"), TransferResponse.class);
            return new TransferResult(stored.status(), stored.body(), true, response);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new IllegalStateException("Stored idempotent response is unreadable", e);
        }
    }

    // ---------------------------------------------------------------- validation

    private static BigDecimal validateAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new InvalidTransferException("Amount must be greater than 0");
        }
        BigDecimal stripped = amount.stripTrailingZeros();
        if (stripped.scale() > MONEY_SCALE) {
            throw new InvalidTransferException("Amount must have at most 4 decimal places");
        }
        BigDecimal scaled = amount.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
        if (scaled.precision() - scaled.scale() > MAX_INTEGER_DIGITS) {
            throw new InvalidTransferException("Amount is too large");
        }
        return scaled;
    }

    private static String validateCurrency(String currency) {
        String c = currency.trim().toUpperCase(Locale.ROOT);
        if (!CURRENCY.matcher(c).matches()) {
            throw new InvalidTransferException("Currency must be a 3-letter ISO code");
        }
        return c;
    }

    private static String validatePhone(String phone) {
        if (phone == null || phone.isBlank()) {
            throw new InvalidTransferException("Receiver phone is required");
        }
        return PhoneNumbers.normalize(phone); // +84... and 0... must hash and resolve the same
    }

    private static String validateKey(String key) {
        if (key == null || key.isBlank()) {
            throw new InvalidTransferException("X-Idempotency-Key is required");
        }
        if (key.length() > MAX_KEY_LENGTH) {
            throw new InvalidTransferException("X-Idempotency-Key must be at most 128 characters");
        }
        return key;
    }

    private static String validateDescription(String description) {
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new InvalidTransferException("Description must be at most 255 characters");
        }
        return description;
    }
}
