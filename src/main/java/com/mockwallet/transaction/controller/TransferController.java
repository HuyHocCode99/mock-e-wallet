package com.mockwallet.transaction.controller;

import com.mockwallet.transaction.dto.TransferResponse;
import com.mockwallet.infrastructure.common.response.ApiData;
import com.fasterxml.jackson.databind.JsonNode;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.TransferCommand;
import com.mockwallet.transaction.dto.TransferRequest;
import com.mockwallet.transaction.dto.TransferResult;
import com.mockwallet.transaction.service.TransferFacade;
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

@RestController
@RequestMapping("/api/v1/transfers")
@RequiredArgsConstructor
public class TransferController {

    public static final String IDEMPOTENCY_HEADER = "X-Idempotency-Key";
    public static final String REPLAYED_HEADER = "X-Idempotency-Replayed";
    private static final int MAX_KEY_LENGTH = 128;

    private final TransferFacade transferFacade;

    /**
     * 201 + ApiResponse on success. A retry with the same key returns the stored status and
     * body unchanged, plus "X-Idempotency-Replayed: true". Missing header: 400 (Spring).
     */
    @PostMapping
    @ApiData(value = TransferResponse.class, status = 201)
    public ResponseEntity<JsonNode> transfer(@AuthenticationPrincipal AuthenticatedUser user,
                                             @RequestHeader(IDEMPOTENCY_HEADER) String idempotencyKey,
                                             @Valid @RequestBody TransferRequest request) {
        // Checked before the PIN so a bad key never costs a BCrypt round.
        if (idempotencyKey.isBlank() || idempotencyKey.length() > MAX_KEY_LENGTH) {
            throw new BusinessException(ErrorCode.VALIDATION_ERROR,
                    IDEMPOTENCY_HEADER + " must be 1-" + MAX_KEY_LENGTH + " characters");
        }

        TransferCommand command = new TransferCommand(user.userId(), request.receiverPhone(), request.amount(),
                request.currency(), request.description(), idempotencyKey, request.expectedFee());
        TransferResult result = transferFacade.transfer(command, request.pin(), request.otp());

        ResponseEntity.BodyBuilder response = ResponseEntity.status(result.httpStatus())
                .contentType(MediaType.APPLICATION_JSON);
        if (result.replayed()) {
            response.header(REPLAYED_HEADER, "true");
        }
        return response.body(result.body());
    }
}
