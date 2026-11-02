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
}
