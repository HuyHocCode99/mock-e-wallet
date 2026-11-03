package com.mockwallet.infrastructure.security;

/**
 * @PreAuthorize expression for merchant controllers (layers 2 and 3; layer 1 is the URL rule
 * "/api/v1/merchant/**" in SecurityConfig). Same pattern as {@link AdminOnly}.
 */
public final class MerchantOnly {

    public static final String EXPRESSION = "hasRole('MERCHANT') and @merchantAccess.isActiveMerchant(authentication)";

    private MerchantOnly() {
    }
}
