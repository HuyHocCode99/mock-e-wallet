package com.mockwallet.infrastructure.audit;

import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.security.AdminOnly;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Read-only: the audit log has no write API (rows come only from the audited actions). */
@RestController
@RequestMapping("/api/v1/admin/audit-log")
@PreAuthorize(AdminOnly.EXPRESSION)
@RequiredArgsConstructor
public class AdminAuditController {

    private final AdminAuditService service;

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<AdminAuditView>>> search(
            @RequestParam(required = false) UUID adminId,
            @RequestParam(required = false) UUID targetId,
            @RequestParam(required = false) String action,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.search(adminId, targetId, action, page, size)));
    }
}
