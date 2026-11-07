package com.mockwallet.wallet.controller;

import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.security.AdminOnly;
import com.mockwallet.infrastructure.audit.AdminReasonRequest;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.wallet.dto.AdminWalletView;
import com.mockwallet.wallet.entity.WalletStatus;
import com.mockwallet.wallet.service.AdminWalletService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.IDEMPOTENCY_HEADER;

/** No endpoint changes a balance, by design (see AdminWalletService). */
@RestController
@RequestMapping("/api/v1/admin/wallets")
@PreAuthorize(AdminOnly.EXPRESSION)
@RequiredArgsConstructor
public class AdminWalletController {

    private final AdminWalletService adminWalletService;

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<AdminWalletView>> get(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(adminWalletService.get(id)));
    }

    @PostMapping("/{id}/freeze")
    @ApiData(AdminWalletView.class)
    public ResponseEntity<JsonNode> freeze(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                           @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                           @Valid @RequestBody(required = false) AdminReasonRequest body) {
        return adminWalletService.setStatus(admin.userId(), id, WalletStatus.FROZEN, AdminReasonRequest.reasonOf(body), key)
                .toResponseEntity();
    }

    @PostMapping("/{id}/unfreeze")
    @ApiData(AdminWalletView.class)
    public ResponseEntity<JsonNode> unfreeze(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                             @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                             @Valid @RequestBody(required = false) AdminReasonRequest body) {
        return adminWalletService.setStatus(admin.userId(), id, WalletStatus.ACTIVE, AdminReasonRequest.reasonOf(body), key)
                .toResponseEntity();
    }
}
