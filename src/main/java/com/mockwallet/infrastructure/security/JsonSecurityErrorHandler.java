package com.mockwallet.infrastructure.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.Problems;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.RequiredArgsConstructor;
import org.springframework.http.MediaType;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.stereotype.Component;

import java.io.IOException;

/** Writes 401/403 as application/problem+json (same shape as GlobalExceptionHandler), never an HTML page. */
@Component
@RequiredArgsConstructor
public class JsonSecurityErrorHandler implements AuthenticationEntryPoint, AccessDeniedHandler {

    private final ObjectMapper objectMapper;

    /** 401: no valid authentication. Reports why, if the filter saw a bad token. */
    @Override
    public void commence(HttpServletRequest request, HttpServletResponse response, AuthenticationException ex)
            throws IOException {
        Object jwtError = request.getAttribute(JwtAuthenticationFilter.JWT_ERROR_ATTRIBUTE);
        ErrorCode code;
        if (jwtError == JwtErrorType.EXPIRED) {
            code = ErrorCode.TOKEN_EXPIRED;
        } else if (jwtError != null) {
            code = ErrorCode.TOKEN_INVALID; // signature and malformed look the same to the client
        } else {
            code = ErrorCode.UNAUTHORIZED;
        }
        write(request, response, code);
    }

    /** 403: authenticated, but lacks the required role. */
    @Override
    public void handle(HttpServletRequest request, HttpServletResponse response, AccessDeniedException ex)
            throws IOException {
        write(request, response, ErrorCode.ACCESS_DENIED);
    }

    private void write(HttpServletRequest request, HttpServletResponse response, ErrorCode code) throws IOException {
        response.setStatus(code.getHttpStatus().value());
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.setCharacterEncoding("UTF-8");
        objectMapper.writeValue(response.getOutputStream(),
                Problems.of(code, code.getDefaultMessage(), request.getRequestURI()));
    }
}
