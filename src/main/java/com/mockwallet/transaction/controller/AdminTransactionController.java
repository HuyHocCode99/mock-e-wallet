package com.mockwallet.transaction.controller;

import com.mockwallet.transaction.dto.ReversalResponse;
import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.common.response.PageResponse;
import com.mockwallet.transaction.dto.AdminStats;
import com.mockwallet.transaction.dto.AdminTransactionDetail;
import com.mockwallet.transaction.dto.AdminTransactionView;
import com.mockwallet.transaction.dto.ReversalResult;
import com.mockwallet.transaction.dto.TransactionSearchCriteria;
import com.mockwallet.transaction.entity.TransactionStatus;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.service.AdminTransactionQueryService;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import com.mockwallet.transaction.dto.ReverseRequest;
import com.mockwallet.transaction.service.ReversalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import com.mockwallet.infrastructure.security.AdminOnly;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.util.UUID;

import static com.mockwallet.transaction.controller.TransferController.IDEMPOTENCY_HEADER;
import static com.mockwallet.transaction.controller.TransferController.REPLAYED_HEADER;

/** /api/v1/admin/** is ADMIN-only in SecurityConfig; @PreAuthorize repeats it at method level. */
@RestController
@RequestMapping("/api/v1/admin/transactions")
@RequiredArgsConstructor
public class AdminTransactionController {

    private final ReversalService reversalService;
    private final AdminTransactionQueryService queryService;

    /** Search with optional filters; from/to are ISO-8601 instants (e.g. 2026-11-01T00:00:00Z). */
    @GetMapping
    @PreAuthorize(AdminOnly.EXPRESSION)
    public ResponseEntity<ApiResponse<PageResponse<AdminTransactionView>>> search(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to,
            @RequestParam(required = false) TransactionType type,
            @RequestParam(required = false) TransactionStatus status,
            @RequestParam(required = false) UUID walletId,
            @RequestParam(required = false) BigDecimal minAmount,
            @RequestParam(required = false) BigDecimal maxAmount,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "20") int size) {
        var criteria = new TransactionSearchCriteria(from, to, type, status, walletId, minAmount, maxAmount);
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(queryService.search(criteria, page, size)));
    }

    /** One transaction with its ledger lines and, if reversed, the REVERSAL id. */
    @GetMapping("/{id}")
    @PreAuthorize(AdminOnly.EXPRESSION)
    public ResponseEntity<ApiResponse<AdminTransactionDetail>> detail(@PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(queryService.detail(id)));
    }

    /** Aggregates for the admin dashboard; days are local business days (app.admin.stats-zone). */
    @GetMapping("/stats")
    @PreAuthorize(AdminOnly.EXPRESSION)
    public ResponseEntity<ApiResponse<AdminStats>> stats(
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate to) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(queryService.stats(from, to)));
    }

    @PostMapping("/{id}/reverse")
    @PreAuthorize(AdminOnly.EXPRESSION)
    @ApiData(value = ReversalResponse.class, status = 201)
    public ResponseEntity<JsonNode> reverse(@AuthenticationPrincipal AuthenticatedUser admin,
                                            @PathVariable UUID id,
                                            @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
                                            @Valid @RequestBody ReverseRequest request) {
        ReversalResult result = reversalService.reverse(admin.userId(), id, request.reason(), idempotencyKey);
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON);
        if (result.replayed()) {
            response.header(REPLAYED_HEADER, "true");
        }
        return response.body(result.body());
    }
}
