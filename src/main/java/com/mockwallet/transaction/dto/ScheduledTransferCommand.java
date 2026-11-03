package com.mockwallet.transaction.dto;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One run of a scheduled transfer: the receiver is a WALLET (scheduled_transfers.destination_wallet_id)
 * and the run is identified by (scheduleId, runAt), from which the idempotency key is derived.
 */
public record ScheduledTransferCommand(UUID scheduleId, Instant runAt, UUID senderUserId, UUID sourceWalletId,
                                       UUID destinationWalletId, BigDecimal amount, String currency,
                                       String description) {
}
