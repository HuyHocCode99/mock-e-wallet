package com.mockwallet.infrastructure.exception;

import org.hibernate.exception.ConstraintViolationException;

import java.util.Optional;

public final class ConstraintViolations {

    private ConstraintViolations() {
    }

    /** Name of the violated DB constraint (e.g. "uq_users_phone"), found anywhere in the cause chain. */
    public static Optional<String> constraintName(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof ConstraintViolationException cve && cve.getConstraintName() != null) {
                return Optional.of(cve.getConstraintName());
            }
        }
        return Optional.empty();
    }
}
