package com.mockwallet.transaction.controller;

import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AdminOnly;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.FeeRuleRequest;
import com.mockwallet.transaction.dto.FeeRuleView;
import com.mockwallet.transaction.dto.LimitRuleRequest;
import com.mockwallet.transaction.dto.LimitRuleView;
import com.mockwallet.transaction.service.AdminRuleService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.IDEMPOTENCY_HEADER;

/** Minimal admin API for fee_rules and limit_rules. Rules are never deleted: set active=false. */
@RestController
@RequestMapping("/api/v1/admin")
@PreAuthorize(AdminOnly.EXPRESSION)
@RequiredArgsConstructor
public class AdminRuleController {

    private final AdminRuleService service;

    @GetMapping("/fee-rules")
    public ResponseEntity<ApiResponse<List<FeeRuleView>>> feeRules() {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.listFeeRules()));
    }

    @PostMapping("/fee-rules")
    @ApiData(value = FeeRuleView.class, status = 201)
    public ResponseEntity<JsonNode> createFeeRule(@AuthenticationPrincipal AuthenticatedUser admin,
                                                  @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                                  @Valid @RequestBody FeeRuleRequest request) {
        return service.createFeeRule(admin.userId(), request, key).toResponseEntity();
    }

    @PutMapping("/fee-rules/{id}")
    @ApiData(FeeRuleView.class)
    public ResponseEntity<JsonNode> updateFeeRule(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                                  @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                                  @Valid @RequestBody FeeRuleRequest request) {
        return service.updateFeeRule(admin.userId(), id, request, key).toResponseEntity();
    }

    /** No userId: the default rules. userId: that user's overrides. */
    @GetMapping("/limit-rules")
    public ResponseEntity<ApiResponse<List<LimitRuleView>>> limitRules(@RequestParam(required = false) UUID userId) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.listLimitRules(userId)));
    }

    @PostMapping("/limit-rules")
    @ApiData(value = LimitRuleView.class, status = 201)
    public ResponseEntity<JsonNode> createLimitRule(@AuthenticationPrincipal AuthenticatedUser admin,
                                                    @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                                    @Valid @RequestBody LimitRuleRequest request) {
        return service.createLimitRule(admin.userId(), request, key).toResponseEntity();
    }

    @PutMapping("/limit-rules/{id}")
    @ApiData(LimitRuleView.class)
    public ResponseEntity<JsonNode> updateLimitRule(@AuthenticationPrincipal AuthenticatedUser admin, @PathVariable UUID id,
                                                    @RequestHeader(IDEMPOTENCY_HEADER) String key,
                                                    @Valid @RequestBody LimitRuleRequest request) {
        return service.updateLimitRule(admin.userId(), id, request, key).toResponseEntity();
    }
}
