package com.mockwallet.infrastructure.exception;

import com.mockwallet.wallet.exception.InsufficientFundsException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Every error leaves the API as application/problem+json (RFC 9457).
 * Rule: "detail" never contains stack traces, SQL, table/constraint names or internal amounts.
 */
@Slf4j
@RestControllerAdvice
public class GlobalExceptionHandler {

    // All module exceptions (insufficient funds, wallet not found/active, invalid transfer,
    // idempotency conflict, invalid PIN, duplicate user...) extend BusinessException.
    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<ProblemDetail> handleBusiness(BusinessException ex, HttpServletRequest req) {
        ErrorCode code = ex.getErrorCode();
        log.warn("Business error [{}] on {}: {}", code, req.getRequestURI(), ex.getMessage());
        // InsufficientFunds carries balances in its message: log it, never return it.
        String detail = ex instanceof InsufficientFundsException ? code.getDefaultMessage() : ex.getMessage();
        ProblemDetail problem = Problems.of(code, detail, req.getRequestURI());
        if (ex instanceof RetryableBusinessException retryable) {
            return ResponseEntity.status(problem.getStatus())
                    .header(HttpHeaders.RETRY_AFTER, String.valueOf(retryable.retryAfterSeconds()))
                    .body(problem);
        }
        return respond(problem);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> handleValidation(MethodArgumentNotValidException ex, HttpServletRequest req) {
        Map<String, String> errors = new LinkedHashMap<>();
        for (FieldError fe : ex.getBindingResult().getFieldErrors()) {
            errors.putIfAbsent(fe.getField(), fe.getDefaultMessage()); // message only, never the rejected value
        }
        ex.getBindingResult().getGlobalErrors()
                .forEach(ge -> errors.putIfAbsent(ge.getObjectName(), ge.getDefaultMessage()));
        return respond(Problems.of(ErrorCode.VALIDATION_ERROR, "Request has invalid fields", req.getRequestURI(), errors));
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ResponseEntity<ProblemDetail> handleConstraint(ConstraintViolationException ex, HttpServletRequest req) {
        Map<String, String> errors = new LinkedHashMap<>();
        ex.getConstraintViolations()
                .forEach(v -> errors.putIfAbsent(v.getPropertyPath().toString(), v.getMessage()));
        return respond(Problems.of(ErrorCode.VALIDATION_ERROR, "Request has invalid fields", req.getRequestURI(), errors));
    }

    // e.g. /transactions/not-a-uuid or ?limit=abc. Without this: catch-all -> 500.
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ProblemDetail> handleTypeMismatch(MethodArgumentTypeMismatchException ex, HttpServletRequest req) {
        return respond(Problems.of(ErrorCode.VALIDATION_ERROR, "Invalid value for parameter '" + ex.getName() + "'",
                req.getRequestURI(), Map.of(ex.getName(), "has an invalid format")));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ProblemDetail> handleUnreadable(HttpMessageNotReadableException ex, HttpServletRequest req) {
        return respond(Problems.of(ErrorCode.MALFORMED_REQUEST, ErrorCode.MALFORMED_REQUEST.getDefaultMessage(), req.getRequestURI()));
    }

    @ExceptionHandler(MissingRequestHeaderException.class)
    public ResponseEntity<ProblemDetail> handleMissingHeader(MissingRequestHeaderException ex, HttpServletRequest req) {
        return respond(Problems.of(ErrorCode.MISSING_HEADER, "Missing required header: " + ex.getHeaderName(), req.getRequestURI()));
    }

    // SELECT ... FOR UPDATE waited longer than lock_timeout
    @ExceptionHandler(PessimisticLockingFailureException.class)
    public ResponseEntity<ProblemDetail> handleLockTimeout(PessimisticLockingFailureException ex, HttpServletRequest req) {
        log.warn("Lock acquisition failed on {}", req.getRequestURI());
        return respond(Problems.of(ErrorCode.RESOURCE_BUSY, ErrorCode.RESOURCE_BUSY.getDefaultMessage(), req.getRequestURI()));
    }

    // No free DB connection within hikari connection-timeout (pool exhausted under load).
    // A capacity problem, not a bug: 503 + Retry-After instead of a generic 500.
    /**
     * A row changed under an entity that was read without a lock (@Version mismatch at flush).
     * Like a lock timeout: nothing was written (rollback), the client retries with the same key.
     */
    @ExceptionHandler({OptimisticLockingFailureException.class, jakarta.persistence.OptimisticLockException.class})
    public ResponseEntity<ProblemDetail> handleOptimisticLock(Exception ex, HttpServletRequest req) {
        log.warn("Concurrent update conflict on {}: {}", req.getRequestURI(), ex.getClass().getSimpleName());
        return respond(Problems.of(ErrorCode.RESOURCE_BUSY, ErrorCode.RESOURCE_BUSY.getDefaultMessage(), req.getRequestURI()));
    }

    @ExceptionHandler(CannotCreateTransactionException.class)
    public ResponseEntity<ProblemDetail> handleNoConnection(CannotCreateTransactionException ex, HttpServletRequest req) {
        log.warn("No database connection available on {}", req.getRequestURI());
        ProblemDetail problem = Problems.of(ErrorCode.SERVICE_BUSY, ErrorCode.SERVICE_BUSY.getDefaultMessage(), req.getRequestURI());
        return ResponseEntity.status(problem.getStatus()).header(HttpHeaders.RETRY_AFTER, "1").body(problem);
    }

    // Logs only the constraint name: the DB message would contain the offending values.
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ProblemDetail> handleDataIntegrity(DataIntegrityViolationException ex, HttpServletRequest req) {
        String constraint = ConstraintViolations.constraintName(ex).orElse("unknown");
        log.warn("Data integrity violation on {}: constraint={}", req.getRequestURI(), constraint);
        // Backstop of the row lock in ReversalService: the database refuses a second REVERSAL row.
        ErrorCode code = "uq_tx_reversal_of".equals(constraint) ? ErrorCode.TRANSACTION_ALREADY_REVERSED : ErrorCode.DATA_CONFLICT;
        return respond(Problems.of(code, code.getDefaultMessage(), req.getRequestURI()));
    }

    // Unknown URL (Spring 6.1+). Without this it would fall into the catch-all and become 500.
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ProblemDetail> handleNoResource(NoResourceFoundException ex, HttpServletRequest req) {
        return respond(Problems.of(ErrorCode.RESOURCE_NOT_FOUND, ErrorCode.RESOURCE_NOT_FOUND.getDefaultMessage(), req.getRequestURI()));
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ProblemDetail> handleMethodNotAllowed(HttpRequestMethodNotSupportedException ex, HttpServletRequest req) {
        return respond(Problems.of(ErrorCode.METHOD_NOT_ALLOWED, ErrorCode.METHOD_NOT_ALLOWED.getDefaultMessage(), req.getRequestURI()));
    }

    // @PreAuthorize failures inside controllers
    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<ProblemDetail> handleAccessDenied(AccessDeniedException ex, HttpServletRequest req) {
        return respond(Problems.of(ErrorCode.ACCESS_DENIED, ErrorCode.ACCESS_DENIED.getDefaultMessage(), req.getRequestURI()));
    }

    // Anything unexpected: full stack trace to the log, a fixed message to the client.
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ProblemDetail> handleUnexpected(Exception ex, HttpServletRequest req) {
        log.error("Unhandled exception on {}", req.getRequestURI(), ex);
        return respond(Problems.of(ErrorCode.INTERNAL_ERROR, "An unexpected error occurred. Please try again later.",
                req.getRequestURI()));
    }

    private static ResponseEntity<ProblemDetail> respond(ProblemDetail problem) {
        return ResponseEntity.status(problem.getStatus()).body(problem);
    }
}
