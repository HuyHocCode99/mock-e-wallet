package com.mockwallet.transaction.service;

import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.transaction.dto.HistoryItem;
import com.mockwallet.transaction.dto.HistoryPage;
import com.mockwallet.transaction.dto.TransactionDetail;
import com.mockwallet.transaction.entity.TransactionType;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Query;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Read model for history and transaction details. Each request is exactly ONE SQL statement:
 * a JOIN over ledger_entries, transactions, wallets and users, so there is no N+1.
 * <p>
 * Write paths keep strict module boundaries; this read-only query deliberately joins the
 * tables of several modules to avoid a query per row.
 * <p>
 * readOnly = true: Hibernate skips dirty checking/flush and entity snapshots, and the JDBC
 * connection is read-only, so PostgreSQL rejects any accidental write. No locks are taken.
 */
@Service
@Transactional(readOnly = true)
public class TransactionQueryService {

    public static final int DEFAULT_LIMIT = 20;
    public static final int MAX_LIMIT = 100;
    static final String DEFAULT_CURRENCY = "VND";
    static final String LINKED_BANK = "LINKED_BANK";

    // The wallet id is a scalar subquery, i.e. a constant for the planner: it reads
    // idx_ledger_wallet_time in order and stops after LIMIT rows, whatever the history size.
    // (Joining wallets on user_id instead made the plan depend on statistics: it either joined
    // every row of the wallet before sorting, or scanned the global created_at index. See
    // docs/performance.md.) The subquery also restricts the result to the caller's own wallet.
    //
    // Counterparty = the OTHER side of the transaction: the destination if this entry is the DEBIT
    // (money went out), the source if it is the CREDIT (money came in).
    private static final String HISTORY_SELECT = """
            SELECT le.id            AS entry_id,
                   le.created_at    AS created_at,
                   le.direction     AS direction,
                   le.amount        AS amount,
                   le.balance_after AS balance_after,
                   le.currency      AS currency,
                   t.id             AS tx_id,
                   t.type           AS tx_type,
                   t.status         AS tx_status,
                   t.description    AS description,
                   cpw.wallet_type  AS cp_wallet_type,
                   cpu.phone        AS cp_phone
              FROM ledger_entries le
              JOIN transactions t   ON t.id = le.transaction_id
              LEFT JOIN wallets cpw ON cpw.id = CASE WHEN le.direction = 'DEBIT'
                                                     THEN t.destination_wallet_id
                                                     ELSE t.source_wallet_id END
              LEFT JOIN users cpu   ON cpu.id = cpw.user_id
             WHERE le.wallet_id = (SELECT id FROM wallets WHERE user_id = :userId AND currency = :currency)
            """;

    // Same as (created_at, id) < (:ts, :id), written so "created_at <= :ts" bounds the index scan.
    private static final String AFTER_CURSOR = """
               AND le.created_at <= :ts
               AND (le.created_at < :ts OR le.id < :id)
            """;

    private static final String HISTORY_ORDER = """
             ORDER BY le.created_at DESC, le.id DESC
             LIMIT :limit
            """;

    // The ownership check is part of the WHERE clause: "not yours" and "does not exist"
    // return the same empty result, hence the same 404.
    private static final String DETAIL_SQL = """
            SELECT t.id, t.type, t.status, t.amount, t.fee_amount, t.currency, t.description,
                   t.created_at, t.completed_at,
                   sw.user_id AS src_user, sw.wallet_type AS src_type, su.phone AS src_phone,
                   dw.user_id AS dst_user, dw.wallet_type AS dst_type, du.phone AS dst_phone
              FROM transactions t
              LEFT JOIN wallets sw ON sw.id = t.source_wallet_id
              LEFT JOIN wallets dw ON dw.id = t.destination_wallet_id
              LEFT JOIN users su   ON su.id = sw.user_id
              LEFT JOIN users du   ON du.id = dw.user_id
             WHERE t.id = :txId
               AND (sw.user_id = :userId OR dw.user_id = :userId)
            """;

    @PersistenceContext
    private EntityManager em;

    /**
     * Optional filters of the history (Task 9 follow-up). All are bound parameters; the SQL text only
     * gains fixed fragments. from/to bound the same index scan as the cursor ([from, to)); type and
     * direction filter rows while walking it, so a rare type may scan more of the wallet's history.
     * The cursor is only a position, so it stays valid if the client changes filters.
     */
    public record HistoryFilter(TransactionType type, String direction, Instant from, Instant to) {

        public static final HistoryFilter NONE = new HistoryFilter(null, null, null, null);

        public HistoryFilter {
            if (direction != null && !direction.equals("IN") && !direction.equals("OUT")) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "direction must be IN or OUT");
            }
            if (from != null && to != null && !from.isBefore(to)) {
                throw new BusinessException(ErrorCode.VALIDATION_ERROR, "from must be before to");
            }
        }
    }

    public HistoryPage history(UUID userId, int limit, String cursor) {
        return history(userId, limit, cursor, HistoryFilter.NONE);
    }

    public HistoryPage history(UUID userId, int limit, String cursor, HistoryFilter filter) {
        if (limit < 1 || limit > MAX_LIMIT) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR, "limit must be between 1 and " + MAX_LIMIT);
        }
        HistoryCursor after = cursor == null || cursor.isBlank() ? null : HistoryCursor.decode(cursor);

        StringBuilder sql = new StringBuilder(HISTORY_SELECT);
        if (after != null) sql.append(AFTER_CURSOR);
        if (filter.from() != null) sql.append("   AND le.created_at >= :from\n");
        if (filter.to() != null) sql.append("   AND le.created_at < :to\n");
        if (filter.type() != null) sql.append("   AND t.type = :type\n");
        if (filter.direction() != null) sql.append("   AND le.direction = :direction\n");
        sql.append(HISTORY_ORDER);
        Query query = em.createNativeQuery(sql.toString(), Tuple.class)
                .setParameter("userId", userId)
                .setParameter("currency", DEFAULT_CURRENCY)
                .setParameter("limit", limit + 1); // one extra row tells us whether there is a next page
        if (after != null) {
            query.setParameter("ts", after.createdAt()).setParameter("id", after.id());
        }
        if (filter.from() != null) query.setParameter("from", filter.from());
        if (filter.to() != null) query.setParameter("to", filter.to());
        if (filter.type() != null) query.setParameter("type", filter.type().name());
        if (filter.direction() != null) query.setParameter("direction", "OUT".equals(filter.direction()) ? "DEBIT" : "CREDIT");
        @SuppressWarnings("unchecked")
        List<Tuple> rows = query.getResultList();

        boolean hasMore = rows.size() > limit;
        List<HistoryItem> items = new ArrayList<>(Math.min(rows.size(), limit));
        for (Tuple r : rows.subList(0, Math.min(rows.size(), limit))) {
            String direction = r.get("direction", String.class);
            items.add(new HistoryItem(
                    r.get("entry_id", UUID.class),
                    r.get("tx_id", UUID.class),
                    r.get("tx_type", String.class),
                    r.get("tx_status", String.class),
                    "DEBIT".equals(direction) ? "OUT" : "IN",
                    r.get("amount", BigDecimal.class),
                    r.get("balance_after", BigDecimal.class),
                    String.valueOf(r.get("currency")).trim(),
                    counterparty(str(r.get("cp_wallet_type")), str(r.get("cp_phone"))),
                    str(r.get("description")),
                    toInstant(r.get("created_at"))));
        }
        String next = hasMore && !items.isEmpty()
                ? new HistoryCursor(items.get(items.size() - 1).createdAt(), items.get(items.size() - 1).entryId()).encode()
                : null;
        return new HistoryPage(items, next, hasMore);
    }

    public TransactionDetail detail(UUID userId, UUID transactionId) {
        @SuppressWarnings("unchecked")
        List<Tuple> rows = em.createNativeQuery(DETAIL_SQL, Tuple.class)
                .setParameter("txId", transactionId)
                .setParameter("userId", userId)
                .getResultList();
        if (rows.isEmpty()) {
            throw new NotFoundException("Transaction not found"); // same answer for "not yours"
        }
        Tuple r = rows.get(0);
        boolean outgoing = userId.equals(r.get("src_user", UUID.class));
        String cpType = str(r.get(outgoing ? "dst_type" : "src_type"));
        String cpPhone = str(r.get(outgoing ? "dst_phone" : "src_phone"));
        return new TransactionDetail(
                r.get("id", UUID.class),
                str(r.get("type")),
                str(r.get("status")),
                outgoing ? "OUT" : "IN",
                r.get("amount", BigDecimal.class),
                r.get("fee_amount", BigDecimal.class),
                String.valueOf(r.get("currency")).trim(),
                counterparty(cpType, cpPhone),
                str(r.get("description")),
                toInstant(r.get("created_at")),
                toInstant(r.get("completed_at")));
    }

    private static String counterparty(String walletType, String phone) {
        if ("SYSTEM".equals(walletType)) {
            return LINKED_BANK; // cash-in / cash-out against SYSTEM_CASH (simulated bank)
        }
        return PhoneNumbers.mask(phone);
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    /** The JDBC/Hibernate type of TIMESTAMPTZ in native queries varies; normalize to Instant. */
    private static Instant toInstant(Object o) {
        if (o == null) return null;
        if (o instanceof Instant i) return i;
        if (o instanceof OffsetDateTime odt) return odt.toInstant();
        if (o instanceof Timestamp ts) return ts.toInstant();
        throw new IllegalStateException("Unexpected timestamp type " + o.getClass());
    }
}
