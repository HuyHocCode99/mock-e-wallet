package com.mockwallet.auth.security;

import com.mockwallet.auth.service.UserQueryService;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Component;

/**
 * Layer 3 for merchant APIs: the role in the JWT may be up to 15 minutes old (role removed,
 * account locked), so the database is asked again. Referenced by name from MerchantOnly.EXPRESSION.
 */
@Component("merchantAccess")
@RequiredArgsConstructor
public class MerchantAccess {

    private final UserQueryService userQueryService;

    public boolean isActiveMerchant(Authentication authentication) {
        return authentication != null
                && authentication.getPrincipal() instanceof AuthenticatedUser user
                && userQueryService.isActiveMerchant(user.userId());
    }
}
