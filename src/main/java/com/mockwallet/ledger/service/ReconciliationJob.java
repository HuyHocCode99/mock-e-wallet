package com.mockwallet.ledger.service;

import com.mockwallet.ledger.dto.ReconciliationIssue;
import com.mockwallet.ledger.dto.ReconciliationReport;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.TreeMap;

/**
 * Runs the same 6 checks as GET /api/v1/admin/reconciliation on a schedule (Task 10 follow-up),
 * at night by default because the checks scan whole tables. Read-only (REPEATABLE READ snapshot,
 * no locks). The log line holds check names, counts and ids only: never amounts or balances.
 * Every instance runs it; that is harmless (read-only), just redundant work.
 */
@Slf4j
@Component
@RequiredArgsConstructor
@ConditionalOnProperty(name = "app.reconciliation.schedule.enabled", havingValue = "true", matchIfMissing = true)
class ReconciliationJob {

    private static final int MAX_IDS_LOGGED = 5;

    private final ReconciliationService service;

    @Scheduled(cron = "${app.reconciliation.schedule.cron:0 30 2 * * *}",
               zone = "${app.reconciliation.schedule.zone:Asia/Ho_Chi_Minh}")
    void run() {
        try {
            ReconciliationReport report = service.reconcile();
            if (report.ok()) {
                log.info("Reconciliation OK: {} wallets, {} transactions, {} ledger lines (snapshot {})",
                        report.walletsChecked(), report.transactionsChecked(), report.ledgerEntriesChecked(),
                        report.snapshotAt());
                return;
            }
            Map<ReconciliationIssue.Check, Long> byCheck = new TreeMap<>();
            report.issues().forEach(i -> byCheck.merge(i.check(), 1L, Long::sum));
            log.error("RECONCILIATION FAILED (snapshot {}): {} issue(s) {}; first subjects {}. "
                            + "Details: GET /api/v1/admin/reconciliation",
                    report.snapshotAt(), report.issues().size(), byCheck,
                    report.issues().stream().limit(MAX_IDS_LOGGED).map(ReconciliationIssue::subjectId).toList());
        } catch (RuntimeException e) {
            log.warn("Scheduled reconciliation could not run: {}", e.getClass().getSimpleName());
        }
    }
}
