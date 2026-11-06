package com.mockwallet.transaction.controller;

import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.HistoryPage;
import com.mockwallet.transaction.dto.TransactionDetail;
import com.mockwallet.transaction.entity.TransactionType;
import com.mockwallet.transaction.service.TransactionQueryService;
import lombok.RequiredArgsConstructor;
import org.springframework.format.annotation.DateTimeFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

@RestController
@RequiredArgsConstructor
public class TransactionQueryController {

    private final TransactionQueryService queryService;

    /**
     * Newest first, keyset-paginated. limit 1..100 (default 20); cursor = nextCursor of the previous page.
     * Optional filters: type (TRANSFER, CASH_IN, CASH_OUT, REVERSAL), direction (IN/OUT), [from, to) as ISO instants.
     */
    @GetMapping("/api/v1/wallet/transactions")
    public ResponseEntity<ApiResponse<HistoryPage>> history(
            @AuthenticationPrincipal AuthenticatedUser user,
            @RequestParam(defaultValue = "" + TransactionQueryService.DEFAULT_LIMIT) int limit,
            @RequestParam(required = false) String cursor,
            @RequestParam(required = false) TransactionType type,
            @RequestParam(required = false) String direction,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant from,
            @RequestParam(required = false) @DateTimeFormat(iso = DateTimeFormat.ISO.DATE_TIME) Instant to) {
        TransactionQueryService.HistoryFilter filter = new TransactionQueryService.HistoryFilter(type, direction, from, to);
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore()) // contains balances
                .body(ApiResponse.success(queryService.history(user.userId(), limit, cursor, filter)));
    }

    /** Only the owner of the source or destination wallet; anyone else gets 404, not 403. */
    @GetMapping("/api/v1/transactions/{id}")
    public ResponseEntity<ApiResponse<TransactionDetail>> detail(@AuthenticationPrincipal AuthenticatedUser user,
                                                                 @PathVariable UUID id) {
        return ResponseEntity.ok()
                .cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(queryService.detail(user.userId(), id)));
    }
}
