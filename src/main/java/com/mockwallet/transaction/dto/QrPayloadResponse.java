package com.mockwallet.transaction.dto;

/** payload is the string to encode in the QR image. amount/note are null for a "static" QR. */
public record QrPayloadResponse(String payload, String receiverPhone, String amount, String note) {
}
