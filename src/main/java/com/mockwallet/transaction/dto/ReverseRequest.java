package com.mockwallet.transaction.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** The reason is stored as the REVERSAL transaction's description (the audit trail). */
public record ReverseRequest(@NotBlank @Size(max = 255) String reason) {
}
