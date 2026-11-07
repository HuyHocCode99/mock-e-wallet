package com.mockwallet.infrastructure.exception;

import org.junit.jupiter.api.Test;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockHttpServletRequest;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @Test
    void unexpectedErrorReturnsGeneric500WithoutInternals() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/transfers");
        RuntimeException boom = new IllegalStateException(
                "ERROR: relation \"ledger_entries\" ... SELECT * FROM wallets WHERE id = ?");

        ResponseEntity<ProblemDetail> res = handler.handleUnexpected(boom, req);
        ProblemDetail p = res.getBody();

        assertThat(res.getStatusCode().value()).isEqualTo(500);
        assertThat(p.getProperties()).containsEntry("code", "INTERNAL_ERROR");
        String everything = p.toString();
        assertThat(everything).doesNotContain("ledger_entries", "SELECT", "wallets", "IllegalStateException");
    }

    @Test
    void exhaustedConnectionPoolIs503WithRetryAfter() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/transfers");
        var ex = new org.springframework.transaction.CannotCreateTransactionException("Could not open JPA EntityManager",
                new java.sql.SQLTransientConnectionException("HikariPool-1 - Connection is not available, request timed out after 3000ms"));

        ResponseEntity<ProblemDetail> res = handler.handleNoConnection(ex, req);

        assertThat(res.getStatusCode().value()).isEqualTo(503);
        assertThat(res.getHeaders().getFirst("Retry-After")).isEqualTo("1");
        assertThat(res.getBody().getProperties()).containsEntry("code", "SERVICE_BUSY");
        assertThat(res.getBody().toString()).doesNotContain("HikariPool");
    }

    /** Task 20, F5: a stale @Version write is a retryable 409, not a 500. */
    @Test
    void optimisticLockConflictIs409ResourceBusy() {
        MockHttpServletRequest req = new MockHttpServletRequest("POST", "/api/v1/transfers");
        var ex = new org.springframework.orm.ObjectOptimisticLockingFailureException("com.mockwallet.wallet.entity.Wallet", "id-1");

        ResponseEntity<ProblemDetail> res = handler.handleOptimisticLock(ex, req);

        assertThat(res.getStatusCode().value()).isEqualTo(409);
        assertThat(res.getBody().getProperties()).containsEntry("code", "RESOURCE_BUSY");
        assertThat(res.getBody().toString()).doesNotContain("Wallet", "id-1");
    }
}
