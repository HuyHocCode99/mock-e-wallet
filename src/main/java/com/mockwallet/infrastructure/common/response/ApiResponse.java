package com.mockwallet.infrastructure.common.response;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Envelope for SUCCESSFUL responses. Errors use RFC 9457 ProblemDetail
 * (see {@link com.mockwallet.infrastructure.exception.Problems}).
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record ApiResponse<T>(String code, String message, T data) {

    public static final String SUCCESS = "SUCCESS";

    public static <T> ApiResponse<T> success(T data) {
        return new ApiResponse<>(SUCCESS, "Success", data);
    }

    public static <T> ApiResponse<T> success(String message, T data) {
        return new ApiResponse<>(SUCCESS, message, data);
    }
}
