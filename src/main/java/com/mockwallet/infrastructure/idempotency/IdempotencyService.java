package com.mockwallet.infrastructure.idempotency;

import java.util.Optional;
import java.util.UUID;

/**
 * Must run in the same transaction as the business write, so the key and the money
 * movement commit or roll back together.
 */
public interface IdempotencyService {

    /**
     * Claims the key for this request.
     * <ul>
     *   <li>empty: first time, caller must process the request and then call {@link #complete}</li>
     *   <li>present: same request already COMPLETED, return this response without processing</li>
     * </ul>
     * @throws com.mockwallet.infrastructure.exception.IdempotencyConflictException
     *         if the key was used with a different payload, or is not completed
     */
    Optional<StoredResponse> claim(UUID userId, String key, String requestHash);

    /** Marks the claimed key COMPLETED and stores the response to replay. */
    void complete(UUID userId, String key, UUID transactionId, int responseStatus, Object responseBody);

    /**
     * Claim -> run -> store, or replay. For simple write APIs (admin actions): the action runs
     * inside the caller's transaction and returns the full response body (e.g. ApiResponse).
     * Key format (1..128 chars) is validated here.
     */
    IdempotentResponse execute(UUID userId, String key, String requestHash, int successStatus,
                               java.util.function.Supplier<Object> action);
}
