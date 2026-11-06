package com.mockwallet.transaction.dto;

import java.time.Instant;

/**
 * payload is the string to encode in the QR image. amount/note are null for a "static" QR.
 * expiresAt: only for a dynamic QR (with amount); a static QR never expires.
 */
public record QrPayloadResponse(String payload, String receiverPhone, String amount, String note, Instant expiresAt) {
}
