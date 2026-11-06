package com.mockwallet.transaction.dto;

import java.time.Instant;

/**
 * The QR is authentic (signed by this server, not modified) and, if it has an amount, not expired.
 * This does NOT prove the receiver is who the payer intends: the app must show receiverPhoneMasked
 * and ask for confirmation. amount/note are only suggestions to pre-fill the transfer form.
 */
public record QrVerifyResponse(String receiverPhone, String receiverPhoneMasked, String amount, String note,
                               boolean receiverActive, Instant expiresAt) {
}
