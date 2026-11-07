package com.mockwallet.transaction.controller;

import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.audit.AdminReasonRequest;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.security.AdminOnly;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.AdminScheduleView;
import com.mockwallet.transaction.entity.ScheduleStatus;
import com.mockwallet.transaction.service.AdminScheduledTransferService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.IDEMPOTENCY_HEADER;

@RestController
@RequestMapping("/api/v1/admin/scheduled-transfers")
@PreAuthorize(AdminOnly.EXPRESSION)
@RequiredArgsConstructor
public class AdminScheduledTransferController {

    private final AdminScheduledTransferService service;

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<AdminScheduleView>>> search(
            @RequestParam(required = false) UUID userId,
            @RequestParam(required = false) ScheduleStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.search(userId, status, page, size)));
    }

    @PostMapping("/{id}/cancel")
    @ApiData(AdminScheduleView.class)
    public ResponseEntity<JsonNode> cancel(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                           @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                           @Valid @RequestBody(required = false) AdminReasonRequest body) {
        return service.cancel(admin.userId(), id, AdminReasonRequest.reasonOf(body), key).toResponseEntity();
    }
}
