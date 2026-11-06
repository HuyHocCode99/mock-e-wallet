package com.mockwallet.transaction.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.idempotency.IdempotencyService;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import com.mockwallet.infrastructure.idempotency.StoredResponse;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.CashResponse;
import com.mockwallet.transaction.dto.CashResult;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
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

/**
 * Simulated cash-in (top-up) and cash-out (withdrawal) against the SYSTEM_CASH wallet.
 * <pre>
 *   CASH_IN : DEBIT SYSTEM_CASH, CREDIT user   (source = SYSTEM_CASH, destination = user)
 *   CASH_OUT: DEBIT user,        CREDIT SYSTEM_CASH (source = user, destination = SYSTEM_CASH)
 * </pre>
 * Rule for transactions.source/destination: source = the DEBITED wallet, destination = the
 * CREDITED wallet, the same as TRANSFER. Satisfies ck_tx_wallets for both types.
 * <p>
 * Known limitation: every call locks the single SYSTEM_CASH row, so all cash operations of
 * all users are serialized on it (hot row).
 */
@Service
@RequiredArgsConstructor
public class CashService {

    static final int RESPONSE_STATUS_CREATED = 201;
    private static final int MONEY_SCALE = 4;
    private static final int MAX_INTEGER_DIGITS = 15;
    private static final int MAX_KEY_LENGTH = 128;
    private static final int MAX_DESCRIPTION_LENGTH = 255;

    private final IdempotencyService idempotencyService;
    private final UserQueryService userQueryService;
    private final WalletService walletService;
    private final DoubleEntryBooker booker;
    private final FeeService feeService;
    private final LimitService limitService;
    private final TransactionEvents events;
    private final ObjectMapper objectMapper;

    @Transactional(rollbackFor = Exception.class)
    public CashResult cashIn(CashCommand cmd) {
        return book(TransactionType.CASH_IN, cmd);
    }

    @Transactional(rollbackFor = Exception.class)
    public CashResult cashOut(CashCommand cmd) {
        return book(TransactionType.CASH_OUT, cmd);
    }

    /** Runs inside the caller's (public method's) transaction. */
    private CashResult book(TransactionType type, CashCommand cmd) {
        // 1. Validate input (no DB access)
        Objects.requireNonNull(cmd.userId(), "userId must come from the JWT");
        BigDecimal amount = validateAmount(cmd.amount());
        String currency = cmd.currency().trim().toUpperCase(Locale.ROOT);
        String key = validateKey(cmd.idempotencyKey());
        String description = validateDescription(cmd.description());
        UUID userId = cmd.userId();

        // 2-3. Idempotency first. The type is part of the hash, so one key cannot be
        //      replayed as a different operation (cash-in key reused for a cash-out).
        String requestHash = RequestHasher.sha256Hex(String.join("|",
                type.name(), userId.toString(), amount.toPlainString(), currency));
        Optional<StoredResponse> stored = idempotencyService.claim(userId, key, requestHash);
        if (stored.isPresent()) {
            return replay(stored.get());
        }

        // 4. Wallet ids only (no unlocked Wallet entity in this transaction)
        if (!userQueryService.isActive(userId)) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_ACTIVE);
        }
        UUID userWalletId = walletService.getWalletId(userId, currency);
        UUID cashWalletId = walletService.getSystemWalletId(WalletService.SYSTEM_CASH);

        // 4b. Fee, if a fee_rules row matches (pure; decides whether SYSTEM_FEE must be locked too)
        FeeCalculator.Quote quote = feeService.quote(type, currency, amount);
        BigDecimal fee = quote.fee();
        FeeService.requireExpected(cmd.expectedFee(), fee);   // before any lock: nothing to undo
        UUID feeWalletId = quote.hasFee() ? walletService.getSystemWalletId(WalletService.SYSTEM_FEE) : null;

        // 5. Lock every row that moves, SYSTEM_CASH (and SYSTEM_FEE) included, in the one global UUID order
        List<UUID> toLock = new ArrayList<>(List.of(userWalletId, cashWalletId));
        if (feeWalletId != null) {
            toLock.add(feeWalletId);
        }
        Map<UUID, WalletSnapshot> locked = walletService.lockInOrder(toLock);
        WalletSnapshot userWallet = locked.get(userWalletId);
        WalletSnapshot cashWallet = locked.get(cashWalletId);

        // 6. Re-check on the locked rows
        if (!userId.equals(userWallet.userId())) {
            throw new BusinessException(ErrorCode.ACCESS_DENIED, "Wallet does not belong to user");
        }
        if (!userWallet.isActive()) {
            throw new WalletNotActiveException(userWallet.id());
        }
        if (!cashWallet.isActive()) {
            throw new WalletNotActiveException(cashWallet.id());
        }
        if (!currency.equals(userWallet.currency()) || !currency.equals(cashWallet.currency())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Currency " + currency + " is not supported");
        }
        if (feeWalletId != null && !locked.get(feeWalletId).isActive()) {
            throw new WalletNotActiveException(feeWalletId);
        }

        // 6b. Limits after the user's wallet lock (serializes this user's operations)
        limitService.check(userId, type, currency, amount);

        // 6c. The debited side pays amount + fee: the user on CASH_OUT (checked here), SYSTEM_CASH
        //     (the outside world, may go negative) on CASH_IN.
        if (type == TransactionType.CASH_OUT && userWallet.balance().compareTo(amount.add(fee)) < 0) {
            throw new InsufficientFundsException(userWallet.id(), userWallet.balance(), amount.add(fee));
        }

        // 7-9. Move the money, write the transaction row and the double-entry lines.
        //      debit wallet = source, credit wallet = destination.
        UUID debitWalletId = type == TransactionType.CASH_IN ? cashWalletId : userWalletId;
        UUID creditWalletId = type == TransactionType.CASH_IN ? userWalletId : cashWalletId;
        DoubleEntryBooker.Booking booking = booker.book(type, debitWalletId, creditWalletId, amount,
                fee, feeWalletId, currency, userId, description);
        Transaction tx = booking.transaction();
        Instant now = tx.getCompletedAt();
        BigDecimal userBalanceAfter = type == TransactionType.CASH_IN
                ? booking.creditBalanceAfter() : booking.debitBalanceAfter();

        // Outbox event in THIS transaction (SYSTEM_CASH has no user to notify).
        events.completed(tx, List.of(new TransactionEvents.Recipient(userId,
                type == TransactionType.CASH_IN ? TransactionEvents.Direction.IN : TransactionEvents.Direction.OUT)));

        // 10. Store exact status + body for retries
        CashResponse response = new CashResponse(tx.getId(), type.name(), TransactionStatus.COMPLETED.name(),
                amount, fee, currency, userBalanceAfter, description, now);
        String message = type == TransactionType.CASH_IN ? "Cash-in completed" : "Cash-out completed";
        JsonNode body = objectMapper.valueToTree(ApiResponse.success(message, response));
        idempotencyService.complete(userId, key, tx.getId(), RESPONSE_STATUS_CREATED, body);
        return new CashResult(RESPONSE_STATUS_CREATED, body, false, response);
    }

    private CashResult replay(StoredResponse stored) {
        try {
            CashResponse response = objectMapper.treeToValue(stored.body().get("data"), CashResponse.class);
            return new CashResult(stored.status(), stored.body(), true, response);
        } catch (JsonProcessingException | IllegalArgumentException e) {
            throw new IllegalStateException("Stored idempotent response is unreadable", e);
        }
    }

    // ------------------------------------------------ validation (duplicated from TransferService, see proposal)

    private static BigDecimal validateAmount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Amount must be greater than 0");
        }
        if (amount.stripTrailingZeros().scale() > MONEY_SCALE) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Amount must have at most 4 decimal places");
        }
        BigDecimal scaled = amount.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
        if (scaled.precision() - scaled.scale() > MAX_INTEGER_DIGITS) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Amount is too large");
        }
        return scaled;
    }

    private static String validateKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "X-Idempotency-Key must be 1-128 characters");
        }
        if (key.startsWith(TransferService.SCHEDULED_KEY_PREFIX)) {
            // Same (user, key) namespace as scheduled runs: a client key must not occupy one.
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "X-Idempotency-Key must not start with \"sched:\"");
        }
        return key;
    }

    private static String validateDescription(String description) {
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Description must be at most 255 characters");
        }
        return description;
    }
}
