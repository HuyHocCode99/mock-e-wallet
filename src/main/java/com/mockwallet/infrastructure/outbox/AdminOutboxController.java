package com.mockwallet.infrastructure.outbox;

import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.infrastructure.security.AdminOnly;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;
import java.util.UUID;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.IDEMPOTENCY_HEADER;

@RestController
@RequestMapping("/api/v1/admin/outbox")
@PreAuthorize(AdminOnly.EXPRESSION)
@RequiredArgsConstructor
public class AdminOutboxController {

    private final AdminOutboxService service;

    @GetMapping
    public ResponseEntity<ApiResponse<PageResponse<AdminOutboxView>>> list(
            @RequestParam(defaultValue = "FAILED") OutboxStatus status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(service.list(status, page, size)));
    }

    @GetMapping("/summary")
    public ResponseEntity<ApiResponse<Map<String, Map<String, Long>>>> summary() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.summary()));
    }

    @PostMapping("/{id}/requeue")
    @ApiData(AdminOutboxView.class)
    public ResponseEntity<JsonNode> requeue(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                            @RequestHeader(IDEMPOTENCY_HEADER) String key) {
        return service.requeue(admin.userId(), id, key).toResponseEntity();
    }

    @PostMapping("/requeue-failed")
    @ApiData
    public ResponseEntity<JsonNode> requeueAllFailed(@AuthenticationPrincipal AuthenticatedUser admin,
                                                     @RequestHeader(IDEMPOTENCY_HEADER) String key) {
        return service.requeueAllFailed(admin.userId(), key).toResponseEntity();
    }
}
