package com.mockwallet.auth.controller;

import com.mockwallet.auth.dto.OtpRequest;
import com.mockwallet.auth.dto.OtpRequestResponse;
import com.mockwallet.auth.otp.OtpService;
import com.mockwallet.auth.otp.OtpVerifier;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

/**
 * No X-Idempotency-Key on purpose (like /register and /pin): it only writes Redis and "sends an
 * SMS", which must not run inside the DB transaction IdempotencyService needs. A repeated request
 * just replaces the code, and requests are rate limited.
 */
@RestController
@RequiredArgsConstructor
public class OtpController {

    private final OtpService otpService;

    @PostMapping("/api/v1/otp/request")
    public ResponseEntity<ApiResponse<OtpRequestResponse>> request(@AuthenticationPrincipal AuthenticatedUser user,
                                                                   @Valid @RequestBody OtpRequest request) {
        String context = OtpVerifier.context(request.purpose(), request.receiverPhone(), request.amount());
        OtpService.Issued issued = otpService.request(user.userId(), request.purpose(), context);
        return ResponseEntity.ok(ApiResponse.success("OTP sent",
                new OtpRequestResponse(issued.purpose().name(), issued.expiresInSeconds(), issued.sentTo())));
    }
}
