package com.mockwallet.infrastructure.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.infrastructure.exception.IdempotencyConflictException;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;
import java.util.UUID;

@Service
@RequiredArgsConstructor
@Transactional(propagation = Propagation.MANDATORY)
class IdempotencyServiceImpl implements IdempotencyService {

    private final IdempotencyKeyRepository repository;
    private final ObjectMapper objectMapper;

    @Override
    public Optional<StoredResponse> claim(UUID userId, String key, String requestHash) {
        // If another transaction holds an uncommitted row with this key, this waits for it.
        if (repository.insertIfAbsent(userId, key, requestHash) == 1) {
            return Optional.empty();
        }

        // READ COMMITTED: this new statement sees the row the other transaction committed.
        Optional<IdempotencyKey> found = repository.findByUserIdAndIdempotencyKey(userId, key);
        if (found.isEmpty()) {
            // The conflicting row was an EXPIRED key deleted by the cleanup job between our INSERT
            // and this SELECT. It is gone now, so claim it as a new key (one retry is enough).
            if (repository.insertIfAbsent(userId, key, requestHash) == 1) {
                return Optional.empty();
            }
            found = repository.findByUserIdAndIdempotencyKey(userId, key);
        }
        IdempotencyKey existing = found
                .orElseThrow(() -> new IllegalStateException("Idempotency key vanished after conflict"));

        if (!existing.getRequestHash().equals(requestHash)) {
            throw IdempotencyConflictException.keyReused();
        }
        if (existing.getStatus() == IdempotencyStatus.COMPLETED) {
            return Optional.of(new StoredResponse(existing.getResponseStatus(), existing.getResponseBody()));
        }
        throw IdempotencyConflictException.inProgress();
    }

    @Override
    public void complete(UUID userId, String key, UUID transactionId, int responseStatus, Object responseBody) {
        String json;
        try {
            json = objectMapper.writeValueAsString(responseBody);
        } catch (JsonProcessingException e) {
            throw new IllegalStateException("Cannot serialize idempotent response", e);
        }
        int updated = repository.markCompleted(userId, key, transactionId, (short) responseStatus, json);
        if (updated != 1) {
            throw new IllegalStateException("Idempotency key %s was not IN_PROGRESS".formatted(key));
        }
    }
}
