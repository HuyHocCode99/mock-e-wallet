package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.transaction.exception.InvalidTransferException;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Locale;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * Input rules shared by every money operation (transfer, scheduled transfer, cash in/out, fee quote),
 * written once. The two presets differ only in the error they raise, so each API keeps its error code:
 * {@link #TRANSFER} -> 400 INVALID_TRANSFER, {@link #REQUEST} -> 400 VALIDATION_ERROR.
 * Pure functions, no database access: run them before any lock is taken.
 */
public final class TransactionInputs {

    /** NUMERIC(19,4): 4 decimals, at most 15 integer digits. */
    public static final int MONEY_SCALE = 4;
    static final int MAX_INTEGER_DIGITS = 15;
    static final int MAX_KEY_LENGTH = 128;            // idempotency_keys.idempotency_key
    static final int MAX_DESCRIPTION_LENGTH = 255;    // transactions.description
    /** Idempotency keys derived for scheduled runs ("sched:{id}:{epochSecond}"); clients may not use it. */
    public static final String SCHEDULED_KEY_PREFIX = "sched:";
    private static final Pattern CURRENCY = Pattern.compile("[A-Z]{3}");

    public static final TransactionInputs TRANSFER = new TransactionInputs(InvalidTransferException::new);
    public static final TransactionInputs REQUEST =
            new TransactionInputs(message -> new BusinessException(ErrorCode.VALIDATION_ERROR, message));

    private final Function<String, ? extends BusinessException> error;

    private TransactionInputs(Function<String, ? extends BusinessException> error) {
        this.error = error;
    }

    /** > 0, at most 4 decimals, fits NUMERIC(19,4); returned with scale 4. */
    public BigDecimal amount(BigDecimal amount) {
        if (amount == null || amount.signum() <= 0) {
            throw error.apply("Amount must be greater than 0");
        }
        if (amount.stripTrailingZeros().scale() > MONEY_SCALE) {
            throw error.apply("Amount must have at most 4 decimal places");
        }
        BigDecimal scaled = amount.setScale(MONEY_SCALE, RoundingMode.UNNECESSARY);
        if (scaled.precision() - scaled.scale() > MAX_INTEGER_DIGITS) {
            throw error.apply("Amount is too large");
        }
        return scaled;
    }

    /** Trimmed, upper case, 3 letters (ISO 4217 shape). */
    public String currency(String currency) {
        String c = currency == null ? "" : currency.trim().toUpperCase(Locale.ROOT);
        if (!CURRENCY.matcher(c).matches()) {
            throw error.apply("Currency must be a 3-letter ISO code");
        }
        return c;
    }

    /** Normalized (+84... and 0... resolve to the same user and the same request hash). */
    public String phone(String phone) {
        if (phone == null || phone.isBlank()) {
            throw error.apply("Receiver phone is required");
        }
        return PhoneNumbers.normalize(phone);
    }

    public String description(String description) {
        if (description != null && description.length() > MAX_DESCRIPTION_LENGTH) {
            throw error.apply("Description must be at most 255 characters");
        }
        return description;
    }

    /** 1-128 characters, and never the prefix reserved for scheduled runs. */
    public String clientKey(String key) {
        if (key == null || key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw error.apply("X-Idempotency-Key must be 1-128 characters");
        }
        if (key.startsWith(SCHEDULED_KEY_PREFIX)) {
            // Same (user, key) namespace as scheduled runs: a client key could occupy a future run's key.
            throw error.apply("X-Idempotency-Key must not start with \"" + SCHEDULED_KEY_PREFIX + "\"");
        }
        return key;
    }
}
