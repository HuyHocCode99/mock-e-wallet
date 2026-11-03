package com.mockwallet.infrastructure.security;

/**
 * @PreAuthorize expression for every admin controller (layers 2 and 3; layer 1 is the URL rule
 * in SecurityConfig). "@adminAccess" is a bean in the auth module that re-checks ADMIN + ACTIVE
 * in the database; referring to it by name keeps other modules free of a compile dependency on auth.
 */
public final class AdminOnly {

    public static final String EXPRESSION = "hasRole('ADMIN') and @adminAccess.isActiveAdmin(authentication)";

    private AdminOnly() {
    }
}
