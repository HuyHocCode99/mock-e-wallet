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
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.dto.TransferResponse;
import com.mockwallet.transaction.dto.TransferResult;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.exception.InvalidTransferException;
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
import java.util.ArrayList;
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
 * Nothing in here may call external systems (HTTP, mail, RabbitMQ): the notification event is
 * written to the outbox in this same transaction and published by OutboxRelay after commit.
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
    private final DoubleEntryBooker booker;
    private final FeeService feeService;
    private final LimitService limitService;
    private final TransactionEvents events;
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

        // 5b. Fee (pure: amount, type, rules, time; nothing the wallet locks protect). It must be
        //     known BEFORE locking: SYSTEM_FEE joins the lock set only when fee > 0, and it can
        //     only be locked together with the others in the ONE global UUID order.
        FeeCalculator.Quote quote = feeService.quote(TransactionType.TRANSFER, currency, amount);
        BigDecimal fee = quote.fee();
        UUID feeWalletId = quote.hasFee() ? walletService.getSystemWalletId(WalletService.SYSTEM_FEE) : null;

        // 6. Lock every wallet that moves, in global UUID order (deadlock-free for A->B vs B->A).
        //    SYSTEM_FEE, like SYSTEM_CASH, is a hot row: every paid transfer serializes on it.
        List<UUID> toLock = new ArrayList<>(List.of(sourceWalletId, destinationWalletId));
        if (feeWalletId != null) {
            toLock.add(feeWalletId);
        }
        Map<UUID, WalletSnapshot> locked = walletService.lockInOrder(toLock);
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
        if (feeWalletId != null && !locked.get(feeWalletId).isActive()) {
            throw new WalletNotActiveException(feeWalletId);
        }

        // 7b. Limits AFTER the sender's lock: parallel transfers of this user are serialized by it,
        //     so each one's usage query already sees the ones committed before it.
        limitService.check(senderId, TransactionType.TRANSFER, currency, amount);

        // 7c. The sender pays the fee on top of the amount.
        BigDecimal total = amount.add(fee);
        if (source.balance().compareTo(total) < 0) {
            throw new InsufficientFundsException(source.id(), source.balance(), total);
        }

        // 8-10. Move the money, write the transaction row (fee_amount) and 2 or 3 ledger lines
        DoubleEntryBooker.Booking booking = booker.book(TransactionType.TRANSFER, sourceWalletId,
                destinationWalletId, amount, fee, feeWalletId, currency, senderId, description);
        Transaction tx = booking.transaction();
        BigDecimal sourceBalanceAfter = booking.debitBalanceAfter();
        Instant now = tx.getCompletedAt();

        // 10b. Outbox event in THIS transaction: it exists if and only if the transfer commits.
        events.completed(tx, List.of(
                new TransactionEvents.Recipient(senderId, TransactionEvents.Direction.OUT),
                new TransactionEvents.Recipient(receiverId, TransactionEvents.Direction.IN)));

        // 11. Store the exact HTTP status + body for retries, 12. return them
        TransferResponse response = new TransferResponse(
                tx.getId(), TransactionStatus.COMPLETED.name(), amount, fee,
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
