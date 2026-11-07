package com.mockwallet.transaction.controller;

import com.mockwallet.transaction.dto.CashResponse;
import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.CashInRequest;
import com.mockwallet.transaction.dto.CashOutRequest;
import com.mockwallet.transaction.dto.CashResult;
import com.mockwallet.transaction.service.CashFacade;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import static com.mockwallet.transaction.controller.TransferController.IDEMPOTENCY_HEADER;
import static com.mockwallet.transaction.controller.TransferController.REPLAYED_HEADER;

/**
 * Simulated linked-bank top-up / withdrawal. Lives in the transaction module because it
 * writes the transactions table; the wallet module is used through WalletService only.
 */
@RestController
@RequestMapping("/api/v1/wallet")
@RequiredArgsConstructor
public class WalletCashController {

    private static final int MAX_KEY_LENGTH = 128;

    private final CashFacade cashFacade;

    @PostMapping("/cash-in")
    @ApiData(value = CashResponse.class, status = 201)
    public ResponseEntity<JsonNode> cashIn(@AuthenticationPrincipal AuthenticatedUser user,
                                           @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
                                           @Valid @RequestBody CashInRequest request) {
        checkKey(idempotencyKey);
        return toResponse(cashFacade.cashIn(new CashCommand(user.userId(), request.amount(), request.currency(),
                request.description(), idempotencyKey, request.expectedFee())));
    }

    @PostMapping("/cash-out")
    @ApiData(value = CashResponse.class, status = 201)
    public ResponseEntity<JsonNode> cashOut(@AuthenticationPrincipal AuthenticatedUser user,
                                            @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
                                            @Valid @RequestBody CashOutRequest request) {
        checkKey(idempotencyKey);  // before the PIN, so a bad key never costs a BCrypt round
        return toResponse(cashFacade.cashOut(new CashCommand(user.userId(), request.amount(), request.currency(),
                request.description(), idempotencyKey, request.expectedFee()), request.pin(), request.otp()));
    }

    private static void checkKey(String key) {
        if (key.isBlank() || key.length() > MAX_KEY_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    IDEMPOTENCY_HEADER + " must be 1-" + MAX_KEY_LENGTH + " characters");
        }
    }

    private static ResponseEntity<JsonNode> toResponse(CashResult result) {
        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON);
        if (result.replayed()) {
            response.header(REPLAYED_HEADER, "true");
        }
        return response.body(result.body());
    }
}
