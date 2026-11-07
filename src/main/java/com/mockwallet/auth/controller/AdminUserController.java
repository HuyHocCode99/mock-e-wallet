package com.mockwallet.auth.controller;

import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.auth.dto.AdminUserDetail;
import com.mockwallet.auth.dto.AdminUserView;
import com.mockwallet.auth.dto.ChangeRoleRequest;
import com.mockwallet.auth.entity.UserRole;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.infrastructure.security.AdminOnly;
import com.mockwallet.auth.service.AdminUserService;
import com.mockwallet.infrastructure.audit.AdminReasonRequest;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.IDEMPOTENCY_HEADER;

/** Layer 1: URL rule in SecurityConfig. Layers 2+3 here: hasRole('ADMIN') and ADMIN+ACTIVE in the DB. */
@RestController
@RequestMapping("/api/v1/admin/users")
@PreAuthorize(AdminOnly.EXPRESSION)
@RequiredArgsConstructor
public class AdminUserController {

    private final AdminUserService adminUserService;

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<AdminUserView>>> search(
            @RequestParam(required = false) String phone,
            @RequestParam(required = false) UserStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(adminUserService.search(phone, status, page, size)));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<AdminUserDetail>> get(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(adminUserService.get(id)));
    }

    @PostMapping("/{id}/lock")
    @ApiData(AdminUserView.class)
    public ResponseEntity<JsonNode> lock(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                         @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                         @Valid @RequestBody(required = false) AdminReasonRequest body) {
        return adminUserService.setStatus(admin.userId(), id, UserStatus.LOCKED, AdminReasonRequest.reasonOf(body), key)
                .toResponseEntity();
    }

    @PostMapping("/{id}/role")
    @ApiData(AdminUserView.class)
    public ResponseEntity<JsonNode> changeRole(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                               @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                               @Valid @RequestBody ChangeRoleRequest request) {
        return adminUserService.setRole(admin.userId(), id, UserRole.valueOf(request.role()), request.reason(), key)
                .toResponseEntity();
    }

    @PostMapping("/{id}/unlock")
    @ApiData(AdminUserView.class)
    public ResponseEntity<JsonNode> unlock(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                           @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                           @Valid @RequestBody(required = false) AdminReasonRequest body) {
        return adminUserService.setStatus(admin.userId(), id, UserStatus.ACTIVE, AdminReasonRequest.reasonOf(body), key)
                .toResponseEntity();
    }
}
