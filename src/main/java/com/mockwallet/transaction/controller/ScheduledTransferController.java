package com.mockwallet.transaction.controller;

import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.CreateScheduleRequest;
import com.mockwallet.transaction.dto.ScheduleView;
import com.mockwallet.transaction.service.ScheduledTransferFacade;
import com.mockwallet.transaction.service.ScheduledTransferService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.IDEMPOTENCY_HEADER;

/** The owner's scheduled transfers. userId always comes from the JWT; someone else's id answers 404. */
@RestController
@RequestMapping("/api/v1/scheduled-transfers")
@RequiredArgsConstructor
public class ScheduledTransferController {

    private final ScheduledTransferFacade facade;
    private final ScheduledTransferService service;

    @PostMapping
    @ApiData(value = ScheduleView.class, status = 201)
    public ResponseEntity<JsonNode> create(@AuthenticationPrincipal AuthenticatedUser user,
                                           @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                           @Valid @RequestBody CreateScheduleRequest request) {
        return facade.create(user.userId(), request, key).toResponseEntity();
    }

    @GetMapping
    public ResponseEntity<ApiResponse<List<ScheduleView>>> list(@AuthenticationPrincipal AuthenticatedUser user) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.list(user.userId())));
    }

    @GetMapping("/{id}")
    public ResponseEntity<ApiResponse<ScheduleView>> get(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.get(user.userId(), id)));
    }

    @PostMapping("/{id}/pause")
    @ApiData(ScheduleView.class)
    public ResponseEntity<JsonNode> pause(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                          @RequestHeader(IDEMPOTENCY_HEADER) String key) {
        return service.pause(user.userId(), id, key).toResponseEntity();
    }

    @PostMapping("/{id}/resume")
    @ApiData(ScheduleView.class)
    public ResponseEntity<JsonNode> resume(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                           @RequestHeader(IDEMPOTENCY_HEADER) String key) {
        return service.resume(user.userId(), id, key).toResponseEntity();
    }

    @PostMapping("/{id}/cancel")
    @ApiData(ScheduleView.class)
    public ResponseEntity<JsonNode> cancel(@AuthenticationPrincipal AuthenticatedUser user, @PathVariable UUID id,
                                           @RequestHeader(IDEMPOTENCY_HEADER) String key) {
        return service.cancel(user.userId(), id, key).toResponseEntity();
    }
}
