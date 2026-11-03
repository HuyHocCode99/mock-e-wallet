package com.mockwallet.auth.security;

import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Bean "adminAccess": third layer for admin endpoints, referenced by name from
 * {@link com.mockwallet.infrastructure.security.AdminOnly#EXPRESSION}.
 * The first two layers (URL rule + hasRole) trust the JWT, which can be up to 15 minutes old;
 * this one checks the database, so a demoted or locked admin loses access immediately.
 */
@Component("adminAccess")
@RequiredArgsConstructor
public class AdminAccess {

    private final UserQueryService userQueryService;

    public boolean isActiveAdmin(Authentication authentication) {
        return authentication != null
                && authentication.getPrincipal() instanceof AuthenticatedUser user
                && userQueryService.isActiveAdmin(user.userId());
    }
}
