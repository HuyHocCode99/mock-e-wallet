package com.mockwallet.ledger.controller;

import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.ledger.dto.ReconciliationReport;
import com.mockwallet.ledger.service.ReconciliationService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import com.mockwallet.infrastructure.security.AdminOnly;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequiredArgsConstructor
public class AdminReconciliationController {

    private final ReconciliationService reconciliationService;

    /** Empty "issues" (ok = true) means every invariant holds at the snapshot time. */
    @GetMapping("/api/v1/admin/reconciliation")
    @PreAuthorize(AdminOnly.EXPRESSION)
    public ResponseEntity<ApiResponse<ReconciliationReport>> reconcile() {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(reconciliationService.reconcile()));
    }
}
