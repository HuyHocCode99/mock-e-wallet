package com.mockwallet.transaction.controller;

import com.mockwallet.transaction.dto.CashResponse;
import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.CashCommand;
import com.mockwallet.transaction.dto.CashInRequest;
import com.mockwallet.transaction.dto.CashOutRequest;
import com.mockwallet.transaction.service.CashFacade;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import com.mockwallet.transaction.service.TransactionInputs;
import static com.mockwallet.infrastructure.idempotency.IdempotentResult.IDEMPOTENCY_HEADER;


/**
 * Simulated linked-bank top-up / withdrawal. Lives in the transaction module because it
 * writes the transactions table; the wallet module is used through WalletService only.
 */
@RestController
@RequestMapping("/api/v1/wallet")
@RequiredArgsConstructor
public class WalletCashController {

    private final CashFacade cashFacade;

    @PostMapping("/cash-in")
    @ApiData(value = CashResponse.class, status = 201)
    public ResponseEntity<JsonNode> cashIn(@AuthenticationPrincipal AuthenticatedUser user,
                                           @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
                                           @Valid @RequestBody CashInRequest request) {
        checkKey(idempotencyKey);
        return cashFacade.cashIn(new CashCommand(user.userId(), request.amount(), request.currency(),
                request.description(), idempotencyKey, request.expectedFee())).toResponseEntity();
    }

    @PostMapping("/cash-out")
    @ApiData(value = CashResponse.class, status = 201)
    public ResponseEntity<JsonNode> cashOut(@AuthenticationPrincipal AuthenticatedUser user,
                                            @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
                                            @Valid @RequestBody CashOutRequest request) {
        checkKey(idempotencyKey);  // before the PIN, so a bad key never costs a BCrypt round
        return cashFacade.cashOut(new CashCommand(user.userId(), request.amount(), request.currency(),
                request.description(), idempotencyKey, request.expectedFee()), request.pin(), request.otp()).toResponseEntity();
    }

    private static void checkKey(String key) {
        TransactionInputs.REQUEST.clientKey(key);
    }
}
