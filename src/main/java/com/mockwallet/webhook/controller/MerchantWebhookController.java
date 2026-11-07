package com.mockwallet.webhook.controller;

import com.mockwallet.webhook.dto.WebhookSecretResponse;
import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.idempotency.IdempotentResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.infrastructure.security.MerchantOnly;
import com.mockwallet.webhook.dto.CreateWebhookRequest;
import com.mockwallet.webhook.dto.WebhookEndpointView;
import com.mockwallet.webhook.service.MerchantWebhookFacade;
import com.mockwallet.webhook.service.MerchantWebhookService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

/** Layer 1: URL rule in SecurityConfig. Layers 2+3: hasRole('MERCHANT') and MERCHANT+ACTIVE in the DB. */
@RestController
@RequestMapping("/api/v1/merchant/webhooks")
@PreAuthorize(MerchantOnly.EXPRESSION)
@RequiredArgsConstructor
public class MerchantWebhookController {

    private final MerchantWebhookFacade facade;
    private final MerchantWebhookService service;

    @GetMapping
    public ResponseEntity<ApiResponse<List<WebhookEndpointView>>> list(@AuthenticationPrincipal AuthenticatedUser merchant) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(ApiResponse.success(service.list(merchant.userId())));
    }

    @PostMapping
    @ApiData(value = WebhookSecretResponse.class, status = 201)
    public ResponseEntity<JsonNode> create(@AuthenticationPrincipal AuthenticatedUser merchant,
                                           @RequestHeader("X-Idempotency-Key") String key,
                                           @Valid @RequestBody CreateWebhookRequest request) {
        return noStore(facade.create(merchant.userId(), request.url(), key));
    }

    @PostMapping("/{id}/rotate-secret")
    @ApiData(WebhookSecretResponse.class)
    public ResponseEntity<JsonNode> rotateSecret(@AuthenticationPrincipal AuthenticatedUser merchant, @PathVariable UUID id,
                                                 @RequestHeader("X-Idempotency-Key") String key,
                                                 @RequestParam(defaultValue = "24") int graceHours) {
        return noStore(service.rotateSecret(merchant.userId(), id, graceHours, key));
    }

    /** Re-enables an endpoint (e.g. after it switched itself off following repeated failures). */
    @PostMapping("/{id}/enable")
    @ApiData(WebhookEndpointView.class)
    public ResponseEntity<JsonNode> enable(@AuthenticationPrincipal AuthenticatedUser merchant, @PathVariable UUID id,
                                           @RequestHeader("X-Idempotency-Key") String key) {
        return facade.enable(merchant.userId(), id, key).toResponseEntity();
    }

    @DeleteMapping("/{id}")
    @ApiData
    public ResponseEntity<JsonNode> delete(@AuthenticationPrincipal AuthenticatedUser merchant, @PathVariable UUID id,
                                           @RequestHeader("X-Idempotency-Key") String key) {
        return service.delete(merchant.userId(), id, key).toResponseEntity();
    }

    /** A response carrying a secret must never be cached by a browser or proxy. */
    private static ResponseEntity<JsonNode> noStore(IdempotentResponse r) {
        ResponseEntity.BodyBuilder builder = ResponseEntity.status(r.httpStatus())
                .contentType(MediaType.APPLICATION_JSON)
                .cacheControl(CacheControl.noStore());
        if (r.replayed()) {
            builder.header(IdempotentResponse.REPLAYED_HEADER, "true");
        }
        return builder.body(r.body());
    }
}
