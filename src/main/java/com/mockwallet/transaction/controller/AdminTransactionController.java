package com.mockwallet.transaction.controller;

import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.ReversalResult;
import com.mockwallet.transaction.dto.ReverseRequest;
import com.mockwallet.transaction.service.ReversalService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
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

    @PostMapping("/{id}/reverse")
    @PreAuthorize("hasRole('ADMIN')")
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
