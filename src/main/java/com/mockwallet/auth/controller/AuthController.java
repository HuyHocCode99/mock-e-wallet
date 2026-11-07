package com.mockwallet.auth.controller;

import com.mockwallet.auth.dto.LoginRequest;
import com.mockwallet.auth.dto.LoginResponse;
import com.mockwallet.auth.dto.RefreshRequest;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.dto.SetPinRequest;
import com.mockwallet.auth.service.LoginService;
import com.mockwallet.auth.service.PinService;
import com.mockwallet.auth.service.RefreshTokenService;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final RegistrationService registrationService;
    private final LoginService loginService;
    private final PinService pinService;
    private final RefreshTokenService refreshTokenService;

    @PostMapping("/register")
    public ResponseEntity<ApiResponse<RegisterResponse>> register(@Valid @RequestBody RegisterRequest request) {
        RegisterResponse response = registrationService.register(request);
        return ResponseEntity.status(HttpStatus.CREATED).body(ApiResponse.success("Registered", response));
    }

    @PostMapping("/login")
    public ResponseEntity<ApiResponse<LoginResponse>> login(@Valid @RequestBody LoginRequest request,
                                                            HttpServletRequest httpRequest) {
        // getRemoteAddr = TCP peer. Behind a trusted reverse proxy, configure
        // server.forward-headers-strategy instead of reading X-Forwarded-For by hand.
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(loginService.login(request, httpRequest.getRemoteAddr())));
    }

    /**
     * New token pair for a valid refresh token; the presented one stops working (rotation).
     * Public (the access token may have expired) and without X-Idempotency-Key, like /login: a
     * replay would have to store the response, and the response contains live tokens.
     */
    @PostMapping("/refresh")
    public ResponseEntity<ApiResponse<LoginResponse>> refresh(@Valid @RequestBody RefreshRequest request) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ApiResponse.success(loginService.refresh(request.refreshToken())));
    }

    /**
     * Logout of this device: the refresh token (and its family) is revoked. Always 200, even for an
     * unknown token (nothing to reveal). The current access token keeps working until it expires
     * (at most 15 minutes); every write re-checks the account status in the database.
     */
    @PostMapping("/logout")
    public ResponseEntity<ApiResponse<Void>> logout(@Valid @RequestBody RefreshRequest request) {
        refreshTokenService.logout(request.refreshToken());
        return ResponseEntity.ok(ApiResponse.success("Logged out", null));
    }

    /** Logout everywhere: every refresh token of the caller. */
    @PostMapping("/logout-all")
    public ResponseEntity<ApiResponse<Map<String, Integer>>> logoutAll(@AuthenticationPrincipal AuthenticatedUser user) {
        int revoked = refreshTokenService.logoutAll(user.userId());
        return ResponseEntity.ok(ApiResponse.success("Logged out on every device", Map.of("revokedSessions", revoked)));
    }

    /** userId comes from the verified JWT, never from the request body. */
    @PostMapping("/pin")
    public ResponseEntity<ApiResponse<Void>> setPin(@AuthenticationPrincipal AuthenticatedUser user,
                                                    @Valid @RequestBody SetPinRequest request) {
        pinService.setPin(user.userId(), request.currentPin(), request.newPin());
        return ResponseEntity.ok(ApiResponse.success("PIN updated", null));
    }
}
