package com.mockwallet.transaction.service;

import com.mockwallet.transaction.entity.LimitRule;
import com.mockwallet.transaction.entity.LimitType;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.exception.LimitExceededException;
import com.mockwallet.transaction.repository.LimitRuleRepository;
import com.mockwallet.transaction.repository.TransactionRepository;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Per-transaction, daily and monthly limits on what a user INITIATES (amount and count).
 *
 * MUST be called after the initiator's wallet is locked (lockInOrder). Every transaction a user
 * initiates locks that wallet, so the lock serializes them: the second of two parallel requests
 * waits for the first to commit, and its usage SELECT (a new statement, READ COMMITTED, so a
 * fresh snapshot) already counts the first. Checked BEFORE the lock, both would read the same
 * "used so far" and both would pass, together exceeding the limit.
 *
 * Rule resolution: for each (transaction_type, limit_type), a user override replaces the default.
 * Rules for the concrete type AND for "ALL" both apply (ALL sums every type the user initiated).
 * "Day" and "month" are calendar periods in app.limits.zone (Asia/Ho_Chi_Minh).
 */
@Service
public class LimitService {

    private static final List<String> EVERY_TYPE =
            List.of(TransactionType.CASH_IN.name(), TransactionType.CASH_OUT.name(), TransactionType.TRANSFER.name());

    private final LimitRuleRepository rules;
    private final TransactionRepository transactions;
    private final ZoneId zone;
    private final Clock clock;

    public LimitService(LimitRuleRepository rules, TransactionRepository transactions,
                        @Value("${app.limits.zone:Asia/Ho_Chi_Minh}") String zone, Clock clock) {
        this.rules = rules;
        this.transactions = transactions;
        this.zone = ZoneId.of(zone);
        this.clock = clock;
    }

    record Window(Instant from, Instant to) {
    }

    @Transactional(propagation = Propagation.MANDATORY)
    public void check(UUID userId, TransactionType type, String currency, BigDecimal amount) {
        List<LimitRule> applicable = rules.findApplicable(userId, currency, List.of(type.name(), LimitRule.ALL_TYPES));
        Instant now = clock.instant();
        for (LimitRule rule : effective(applicable)) {
            if (rule.getLimitType() == LimitType.PER_TRANSACTION) {
                if (amount.compareTo(rule.getMaxAmount()) > 0) {
                    throw new LimitExceededException("Amount above the per-transaction " + scope(rule) + " limit of "
                            + rule.getMaxAmount().toPlainString() + " " + currency);
                }
                continue;
            }
            Window w = window(rule.getLimitType(), now, zone);
            List<String> types = LimitRule.ALL_TYPES.equals(rule.getTransactionType()) ? EVERY_TYPE : List.of(rule.getTransactionType());
            TransactionRepository.Usage used = transactions.usage(userId, currency, types, w.from(), w.to());
            String period = rule.getLimitType() == LimitType.DAILY ? "daily" : "monthly";
            if (used.getTotal().add(amount).compareTo(rule.getMaxAmount()) > 0) {
                throw new LimitExceededException("The " + period + " " + scope(rule) + " limit of "
                        + rule.getMaxAmount().toPlainString() + " " + currency + " would be exceeded");
            }
            if (rule.getMaxCount() != null && used.getCount() + 1 > rule.getMaxCount()) {
                throw new LimitExceededException("The " + period + " " + scope(rule) + " limit of "
                        + rule.getMaxCount() + " transactions would be exceeded");
            }
        }
    }

    /** One rule per (transaction_type, limit_type): the user's override if any, else the default. */
    static List<LimitRule> effective(List<LimitRule> applicable) {
        Map<String, LimitRule> bySlot = new LinkedHashMap<>();
        applicable.stream()
                .sorted(Comparator.comparing((LimitRule r) -> r.getUserId() != null))   // defaults first, overrides replace
                .forEach(r -> bySlot.put(r.getTransactionType() + "|" + r.getLimitType(), r));
        return bySlot.values().stream().sorted(Comparator.comparing(LimitRule::getLimitType)).toList();
    }

    /** [start of today / this month, start of tomorrow / next month) in the given zone. */
    static Window window(LimitType type, Instant now, ZoneId zone) {
        ZonedDateTime local = now.atZone(zone);
        ZonedDateTime start = type == LimitType.DAILY
                ? local.toLocalDate().atStartOfDay(zone)
                : local.toLocalDate().withDayOfMonth(1).atStartOfDay(zone);
        ZonedDateTime end = type == LimitType.DAILY ? start.plusDays(1) : start.plusMonths(1);
        return new Window(start.toInstant(), end.toInstant());
    }

    private static String scope(LimitRule r) {
        return LimitRule.ALL_TYPES.equals(r.getTransactionType()) ? "overall" : r.getTransactionType();
    }
}
