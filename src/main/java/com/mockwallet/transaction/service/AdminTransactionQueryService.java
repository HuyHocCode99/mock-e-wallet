package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.common.Paging;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.ledger.service.LedgerService;
import com.mockwallet.transaction.dto.AdminStats;
import com.mockwallet.transaction.dto.AdminTransactionDetail;
import com.mockwallet.transaction.dto.AdminTransactionView;
import com.mockwallet.transaction.dto.TransactionSearchCriteria;
import com.mockwallet.transaction.entity.Transaction;
import com.mockwallet.transaction.repository.TransactionRepository;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Tuple;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.*;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Admin read side: transaction search (JPA Specification, every value a bound parameter, never
 * string-built SQL) and aggregate statistics (COUNT/SUM/GROUP BY, no entity is loaded).
 */
@Service
public class AdminTransactionQueryService {

    static final int MAX_STATS_DAYS = 366;

    private final TransactionRepository transactionRepository;
    private final LedgerService ledgerService;
    private final ZoneId zone;

    @PersistenceContext
    private EntityManager em;

    public AdminTransactionQueryService(TransactionRepository transactionRepository, LedgerService ledgerService,
                                        @Value("${app.admin.stats-zone:Asia/Ho_Chi_Minh}") String zone) {
        this.transactionRepository = transactionRepository;
        this.ledgerService = ledgerService;
        this.zone = ZoneId.of(zone);
    }

    @Transactional(readOnly = true)
    public PageResponse<AdminTransactionView> search(TransactionSearchCriteria c, int page, int size) {
        if (c.from() != null && c.to() != null && !c.from().isBefore(c.to())) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "from must be before to");
        }
        if ((c.minAmount() != null && c.minAmount().signum() < 0)
                || (c.minAmount() != null && c.maxAmount() != null && c.minAmount().compareTo(c.maxAmount()) > 0)) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Invalid amount range");
        }
        Specification<Transaction> spec = Specification.where(null);
        if (c.from() != null) spec = spec.and((r, q, cb) -> cb.greaterThanOrEqualTo(r.get("createdAt"), c.from()));
        if (c.to() != null) spec = spec.and((r, q, cb) -> cb.lessThan(r.get("createdAt"), c.to()));
        if (c.type() != null) spec = spec.and((r, q, cb) -> cb.equal(r.get("type"), c.type()));
        if (c.status() != null) spec = spec.and((r, q, cb) -> cb.equal(r.get("status"), c.status()));
        if (c.walletId() != null) spec = spec.and((r, q, cb) -> cb.or(
                cb.equal(r.get("sourceWalletId"), c.walletId()), cb.equal(r.get("destinationWalletId"), c.walletId())));
        if (c.minAmount() != null) spec = spec.and((r, q, cb) -> cb.greaterThanOrEqualTo(r.get("amount"), c.minAmount()));
        if (c.maxAmount() != null) spec = spec.and((r, q, cb) -> cb.lessThanOrEqualTo(r.get("amount"), c.maxAmount()));

        return PageResponse.of(transactionRepository.findAll(spec, Paging.newestFirst(page, size, "createdAt")),
                AdminTransactionQueryService::view);
    }

    /** Any transaction, for admins (the user-facing /transactions/{id} only serves the two parties). */
    @Transactional(readOnly = true)
    public AdminTransactionDetail detail(UUID transactionId) {
        Transaction t = transactionRepository.findById(transactionId)
                .orElseThrow(() -> new NotFoundException("Transaction not found"));
        List<AdminTransactionDetail.Line> lines = ledgerService.linesOf(transactionId).stream()
                .map(l -> new AdminTransactionDetail.Line(l.walletId(), l.direction().name(), l.amount(), l.balanceAfter()))
                .toList();
        UUID reversedBy = transactionRepository.findFirstByReversalOfId(transactionId).map(Transaction::getId).orElse(null);
        return new AdminTransactionDetail(view(t), lines, reversedBy);
    }

    private static AdminTransactionView view(Transaction t) {
        return new AdminTransactionView(t.getId(), t.getType().name(), t.getStatus().name(), t.getAmount(),
                t.getFeeAmount(), t.getCurrency(), t.getSourceWalletId(), t.getDestinationWalletId(),
                t.getInitiatedBy(), t.getReversalOfId(), t.getDescription(), t.getCreatedAt(), t.getCompletedAt());
    }

    /**
     * All numbers from one REPEATABLE READ snapshot, so users, balances and daily totals agree
     * with each other. Defaults: the last 7 days including today (in {@link #zone}).
     */
    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public AdminStats stats(LocalDate fromDate, LocalDate toDate) {
        LocalDate today = LocalDate.now(zone);
        LocalDate to = toDate != null ? toDate : today;
        LocalDate from = fromDate != null ? fromDate : to.minusDays(6);
        if (from.isAfter(to) || ChronoUnit.DAYS.between(from, to) >= MAX_STATS_DAYS) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "Date range must be 1.." + MAX_STATS_DAYS + " days");
        }
        Instant fromTs = from.atStartOfDay(zone).toInstant();
        Instant toTs = to.plusDays(1).atStartOfDay(zone).toInstant(); // exclusive

        Map<String, Long> byStatus = new LinkedHashMap<>();
        long totalUsers = 0;
        for (Tuple r : rows("SELECT status AS status, COUNT(*) AS n FROM users GROUP BY status ORDER BY status")) {
            long n = ((Number) r.get("n")).longValue();
            byStatus.put((String) r.get("status"), n);
            totalUsers += n;
        }

        Tuple w = rows("""
                SELECT COUNT(*) FILTER (WHERE wallet_type = 'USER')                          AS user_wallets,
                       COUNT(*) FILTER (WHERE status = 'FROZEN')                             AS frozen,
                       COALESCE(SUM(balance) FILTER (WHERE wallet_type = 'USER'), 0)         AS user_total,
                       COALESCE(SUM(balance) FILTER (WHERE system_code = 'SYSTEM_CASH'), 0)  AS system_cash,
                       COALESCE(SUM(balance) FILTER (WHERE system_code = 'SYSTEM_FEE'), 0)   AS system_fee,
                       COALESCE(SUM(balance), 0)                                             AS all_total
                  FROM wallets""").get(0);

        // Read model: totals over the ledger module's table in the same snapshot (full scan, admin only).
        Tuple l = rows("""
                SELECT COALESCE(SUM(amount) FILTER (WHERE direction = 'DEBIT'), 0)  AS debit,
                       COALESCE(SUM(amount) FILTER (WHERE direction = 'CREDIT'), 0) AS credit
                  FROM ledger_entries""").get(0);

        List<AdminStats.TypeStatusCount> byTypeStatus = rows("""
                        SELECT type AS type, status AS status, COUNT(*) AS n, COALESCE(SUM(amount), 0) AS amount
                          FROM transactions
                         WHERE created_at >= :from AND created_at < :to
                         GROUP BY type, status ORDER BY type, status""", Map.of("from", fromTs, "to", toTs))
                .stream()
                .map(r -> new AdminStats.TypeStatusCount((String) r.get("type"), (String) r.get("status"),
                        ((Number) r.get("n")).longValue(), (BigDecimal) r.get("amount")))
                .toList();

        // The zone is a bound parameter too: (created_at AT TIME ZONE :zone)::date = the local business day.
        List<AdminStats.Daily> daily = rows("""
                        SELECT (created_at AT TIME ZONE :zone)::date AS day,
                               COUNT(*) AS n,
                               COALESCE(SUM(amount) FILTER (WHERE status = 'COMPLETED'
                                        AND type IN ('TRANSFER', 'CASH_IN', 'CASH_OUT')), 0) AS volume
                          FROM transactions
                         WHERE created_at >= :from AND created_at < :to
                         GROUP BY 1 ORDER BY 1""", Map.of("zone", zone.getId(), "from", fromTs, "to", toTs))
                .stream()
                .map(r -> new AdminStats.Daily(toLocalDate(r.get("day")), ((Number) r.get("n")).longValue(),
                        (BigDecimal) r.get("volume")))
                .toList();

        Instant snapshotAt = toInstant(rows("SELECT now() AS t").get(0).get("t"));
        return new AdminStats(snapshotAt, zone.getId(), from, to,
                new AdminStats.Users(totalUsers, byStatus),
                new AdminStats.Wallets(((Number) w.get("user_wallets")).longValue(), ((Number) w.get("frozen")).longValue(),
                        (BigDecimal) w.get("user_total"), (BigDecimal) w.get("system_cash"),
                        (BigDecimal) w.get("system_fee"), (BigDecimal) w.get("all_total")),
                new AdminStats.Ledger((BigDecimal) l.get("debit"), (BigDecimal) l.get("credit")),
                byTypeStatus, daily);
    }

    private List<Tuple> rows(String sql) {
        return rows(sql, Map.of());
    }

    @SuppressWarnings("unchecked")
    private List<Tuple> rows(String sql, Map<String, Object> params) {
        var query = em.createNativeQuery(sql, Tuple.class);
        params.forEach(query::setParameter);
        return query.getResultList();
    }

    private static LocalDate toLocalDate(Object o) {
        if (o instanceof LocalDate d) return d;
        if (o instanceof Date d) return d.toLocalDate();
        throw new IllegalStateException("Unexpected date type " + o);
    }

    private static Instant toInstant(Object o) {
        if (o instanceof Instant i) return i;
        if (o instanceof OffsetDateTime odt) return odt.toInstant();
        if (o instanceof Timestamp ts) return ts.toInstant();
        throw new IllegalStateException("Unexpected timestamp type " + o);
    }
}
