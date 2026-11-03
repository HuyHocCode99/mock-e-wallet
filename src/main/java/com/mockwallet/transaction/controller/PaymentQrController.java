package com.mockwallet.transaction.controller;

import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import com.mockwallet.transaction.dto.QrPayloadResponse;
import com.mockwallet.transaction.dto.QrVerifyRequest;
import com.mockwallet.transaction.dto.QrVerifyResponse;
import com.mockwallet.transaction.service.PaymentQrService;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.*;

import java.math.BigDecimal;

@RestController
@RequestMapping("/api/v1/wallet/qr")
@RequiredArgsConstructor
public class PaymentQrController {

    private final PaymentQrService qrService;

    /** QR of the caller's own wallet; optional amount/note make a "dynamic" QR. */
    @GetMapping
    public ResponseEntity<ApiResponse<QrPayloadResponse>> myQr(@AuthenticationPrincipal AuthenticatedUser user,
                                                               @RequestParam(required = false) BigDecimal amount,
                                                               @RequestParam(required = false) String note) {
        return ResponseEntity.ok(ApiResponse.success(qrService.generate(user.userId(), amount, note)));
    }

    /**
     * Read-only check of a scanned QR (no state change, so no idempotency key). The app shows the
     * result for confirmation, then calls POST /api/v1/transfers, which trusts nothing from the QR.
     */
    @PostMapping("/verify")
    public ResponseEntity<ApiResponse<QrVerifyResponse>> verify(@Valid @RequestBody QrVerifyRequest request) {
        return ResponseEntity.ok(ApiResponse.success(qrService.verify(request.payload())));
    }
}
