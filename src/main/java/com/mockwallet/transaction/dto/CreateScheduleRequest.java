package com.mockwallet.transaction.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

import java.math.BigDecimal;
import java.time.Instant;

/**
 * ONCE: runAt (future). RECURRING: cron (+ optional endAt, maxRuns). The PIN (and the OTP above the
 * OTP threshold) authorizes ALL future runs; they are never stored and never part of the request hash.
 */
public record CreateScheduleRequest(
        @NotBlank String receiverPhone,
        @NotNull BigDecimal amount,
        String currency,
        @NotNull @Pattern(regexp = "ONCE|RECURRING") String scheduleType,
        Instant runAt,
        String cron,
        Instant endAt,
        Integer maxRuns,
        String description,
        @NotBlank String pin,
        String otp) {

    @Override
    public String toString() {   // never print the PIN / OTP
        return "CreateScheduleRequest[" + scheduleType + ", " + amount + "]";
    }
}
