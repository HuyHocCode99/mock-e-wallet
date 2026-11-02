package com.mockwallet.infrastructure.exception;

import org.springframework.http.ProblemDetail;

import java.net.URI;
import java.util.Locale;
import java.util.Map;

/**
 * Builds RFC 9457 (ex-7807) problem responses. Used by the MVC exception handler and by
 * the security 401/403 handler, so every error has the same shape:
 * {type, title, status, detail, instance, code[, errors]}.
 */
public final class Problems {

    private Problems() {
    }

    public static ProblemDetail of(ErrorCode code, String detail, String requestUri) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(code.getHttpStatus(), detail);
        problem.setType(URI.create("/problems/" + code.name().toLowerCase(Locale.ROOT).replace('_', '-')));
        problem.setTitle(code.getDefaultMessage());
        if (requestUri != null) {
            problem.setInstance(URI.create(requestUri));
        }
        problem.setProperty("code", code.name()); // stable machine-readable code
        return problem;
    }

    public static ProblemDetail of(ErrorCode code, String detail, String requestUri, Map<String, String> fieldErrors) {
        ProblemDetail problem = of(code, detail, requestUri);
        problem.setProperty("errors", fieldErrors);
        return problem;
    }
}
