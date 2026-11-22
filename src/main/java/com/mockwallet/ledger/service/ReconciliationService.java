package com.mockwallet.ledger.service;

import com.mockwallet.ledger.dto.ReconciliationIssue;
import com.mockwallet.ledger.dto.ReconciliationIssue.Check;
import com.mockwallet.ledger.dto.ReconciliationReport;
import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import jakarta.persistence.Tuple;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Checks the double-entry invariants over the whole database (checks a-f).
 * <p>
 * REPEATABLE READ: in PostgreSQL this is snapshot isolation, so all six queries see the
 * database as of ONE instant. Under READ COMMITTED each query gets a fresh snapshot, and a
 * transfer committing between two queries would show up as a false mismatch.
 * Read-only RR transactions take no locks and never fail with serialization errors, so live
 * traffic is not blocked. Cost: full scans of wallets/ledger; meant for an admin/batch job.
 */
@Service
public class ReconciliationService {

    private static final String WALLET_VS_LEDGER = """
            SELECT w.id AS id, w.balance AS balance, COALESCE(l.net, 0) AS ledger
              FROM wallets w
              LEFT JOIN (SELECT wallet_id, SUM(CASE WHEN direction = 'CREDIT' THEN amount ELSE -amount END) AS net
                           FROM ledger_entries GROUP BY wallet_id) l ON l.wallet_id = w.id
             WHERE w.balance <> COALESCE(l.net, 0)
            """;

    private static final String SYSTEM_TOTALS = """
            SELECT COALESCE(SUM(amount) FILTER (WHERE direction = 'DEBIT'), 0)  AS debit,
                   COALESCE(SUM(amount) FILTER (WHERE direction = 'CREDIT'), 0) AS credit,
                   COUNT(*) AS entries
              FROM ledger_entries
            """;

    private static final String UNBALANCED_TRANSACTIONS = """
            SELECT t.id AS id,
                   COALESCE(SUM(le.amount) FILTER (WHERE le.direction = 'DEBIT'), 0)  AS debit,
                   COALESCE(SUM(le.amount) FILTER (WHERE le.direction = 'CREDIT'), 0) AS credit,
                   COUNT(le.id) AS lines
              FROM transactions t
              LEFT JOIN ledger_entries le ON le.transaction_id = t.id
             WHERE t.status IN ('COMPLETED', 'REVERSED')
             GROUP BY t.id
            HAVING COUNT(le.id) < 2
                OR COALESCE(SUM(le.amount) FILTER (WHERE le.direction = 'DEBIT'), 0)
                <> COALESCE(SUM(le.amount) FILTER (WHERE le.direction = 'CREDIT'), 0)
            """;

    private static final String NEGATIVE_USER_WALLETS = """
            SELECT id, balance FROM wallets WHERE wallet_type = 'USER' AND balance < 0
            """;

    private static final String LAST_BALANCE_AFTER = """
            SELECT w.id AS id, w.balance AS balance, last.balance_after AS balance_after
              FROM wallets w
              JOIN LATERAL (SELECT balance_after FROM ledger_entries le
                             WHERE le.wallet_id = w.id
                             ORDER BY le.created_at DESC, le.id DESC LIMIT 1) last ON true
             WHERE last.balance_after <> w.balance
            """;

    /** The debited side pays amount + fee, so a transaction's DEBIT lines must add up to exactly that. */
    private static final String TOTAL_VS_AMOUNT_PLUS_FEE = """
            SELECT t.id AS id, t.amount + t.fee_amount AS expected,
                   COALESCE(SUM(le.amount) FILTER (WHERE le.direction = 'DEBIT'), 0) AS debit
              FROM transactions t
              JOIN ledger_entries le ON le.transaction_id = t.id
             WHERE t.status IN ('COMPLETED', 'REVERSED')
             GROUP BY t.id, t.amount, t.fee_amount
            HAVING t.amount + t.fee_amount <> COALESCE(SUM(le.amount) FILTER (WHERE le.direction = 'DEBIT'), 0)
            """;

    @PersistenceContext
    private EntityManager em;

    @Transactional(readOnly = true, isolation = Isolation.REPEATABLE_READ)
    public ReconciliationReport reconcile() {
        List<ReconciliationIssue> issues = new ArrayList<>();

        // (a) cached balance vs ledger
        for (Tuple r : rows(WALLET_VS_LEDGER)) {
            issues.add(new ReconciliationIssue(Check.WALLET_BALANCE_MISMATCH, r.get("id", UUID.class),
                    plain(r.get("ledger")), plain(r.get("balance")), "wallets.balance differs from SUM(CREDIT) - SUM(DEBIT)"));
        }

        // (b) whole ledger balanced
        Tuple totals = rows(SYSTEM_TOTALS).get(0);
        BigDecimal debit = (BigDecimal) totals.get("debit");
        BigDecimal credit = (BigDecimal) totals.get("credit");
        if (debit.compareTo(credit) != 0) {
            issues.add(new ReconciliationIssue(Check.SYSTEM_UNBALANCED, null, plain(debit), plain(credit),
                    "Total DEBIT (expected) differs from total CREDIT (actual)"));
        }

        // (c) every booked transaction balanced on its own
        for (Tuple r : rows(UNBALANCED_TRANSACTIONS)) {
            issues.add(new ReconciliationIssue(Check.TRANSACTION_UNBALANCED, r.get("id", UUID.class),
                    plain(r.get("debit")), plain(r.get("credit")),
                    "Ledger lines: " + r.get("lines") + "; DEBIT (expected) vs CREDIT (actual)"));
        }

        // (d) no USER wallet below zero
        for (Tuple r : rows(NEGATIVE_USER_WALLETS)) {
            issues.add(new ReconciliationIssue(Check.NEGATIVE_USER_BALANCE, r.get("id", UUID.class),
                    "0", plain(r.get("balance")), "USER wallet is negative"));
        }

        // (e) latest balance_after matches the cached balance
        for (Tuple r : rows(LAST_BALANCE_AFTER)) {
            issues.add(new ReconciliationIssue(Check.LAST_BALANCE_AFTER_MISMATCH, r.get("id", UUID.class),
                    plain(r.get("balance_after")), plain(r.get("balance")),
                    "balance_after of the latest ledger line differs from wallets.balance"));
        }

        // (f) fees: DEBIT total = amount + fee_amount
        for (Tuple r : rows(TOTAL_VS_AMOUNT_PLUS_FEE)) {
            issues.add(new ReconciliationIssue(Check.TRANSACTION_TOTAL_MISMATCH, r.get("id", UUID.class),
                    plain(r.get("expected")), plain(r.get("debit")),
                    "DEBIT total of the ledger lines differs from amount + fee_amount"));
        }

        Tuple meta = rows("""
                SELECT current_setting('transaction_isolation') AS iso, now() AS snapshot_at,
                       (SELECT COUNT(*) FROM wallets) AS wallets,
                       (SELECT COUNT(*) FROM transactions) AS txs
                """).get(0);
        return new ReconciliationReport(issues.isEmpty(), (String) meta.get("iso"), toInstant(meta.get("snapshot_at")),
                ((Number) meta.get("wallets")).longValue(), ((Number) meta.get("txs")).longValue(),
                ((Number) totals.get("entries")).longValue(), debit, credit, List.copyOf(issues));
    }

    @SuppressWarnings("unchecked")
    private List<Tuple> rows(String sql) {
        return em.createNativeQuery(sql, Tuple.class).getResultList();
    }

    private static String plain(Object amount) {
        return amount == null ? null : ((BigDecimal) amount).toPlainString();
    }

    private static Instant toInstant(Object o) {
        if (o instanceof Instant i) return i;
        if (o instanceof OffsetDateTime odt) return odt.toInstant();
        if (o instanceof Timestamp ts) return ts.toInstant();
        throw new IllegalStateException("Unexpected timestamp type " + o);
    }
}
