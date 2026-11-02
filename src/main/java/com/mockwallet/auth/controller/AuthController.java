package com.mockwallet.auth.controller;

import com.mockwallet.auth.dto.LoginRequest;
import com.mockwallet.auth.dto.LoginResponse;
import com.mockwallet.auth.dto.RegisterRequest;
import com.mockwallet.auth.dto.RegisterResponse;
import com.mockwallet.auth.dto.SetPinRequest;
import com.mockwallet.auth.service.LoginService;
import com.mockwallet.auth.service.PinService;
import com.mockwallet.auth.service.RegistrationService;
import com.mockwallet.infrastructure.common.response.ApiResponse;
import com.mockwallet.infrastructure.security.AuthenticatedUser;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.Valid;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
@RequiredArgsConstructor
public class AuthController {

    private final RegistrationService registrationService;
    private final LoginService loginService;
    private final PinService pinService;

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
        return ResponseEntity.ok(ApiResponse.success(loginService.login(request, httpRequest.getRemoteAddr())));
    }

    /** userId comes from the verified JWT, never from the request body. */
    @PostMapping("/pin")
    public ResponseEntity<ApiResponse<Void>> setPin(@AuthenticationPrincipal AuthenticatedUser user,
                                                    @Valid @RequestBody SetPinRequest request) {
        pinService.setPin(user.userId(), request.currentPin(), request.newPin());
        return ResponseEntity.ok(ApiResponse.success("PIN updated", null));
    }
}
