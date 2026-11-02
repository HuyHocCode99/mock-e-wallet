package com.mockwallet.wallet.controller;

import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.wallet.dto.WalletView;
import com.mockwallet.wallet.service.WalletService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/wallet")
@RequiredArgsConstructor
public class WalletController {

    static final String DEFAULT_CURRENCY = "VND";

    private final WalletService walletService;

    /** Balance of the caller's wallet (user from the JWT). Plain read, no lock. */
    @GetMapping
    public ResponseEntity<ApiResponse<WalletView>> myWallet(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore()) // balances must never sit in a browser/proxy cache
                .body(ApiResponse.success(walletService.getWalletView(user.userId(), DEFAULT_CURRENCY)));
    }
}
