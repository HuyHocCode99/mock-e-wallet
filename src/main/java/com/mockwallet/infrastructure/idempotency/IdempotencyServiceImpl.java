package com.mockwallet.infrastructure.idempotency;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.mockwallet.infrastructure.exception.IdempotencyConflictException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;

@Service
@Transactional(propagation = Propagation.MANDATORY)
class IdempotencyServiceImpl implements IdempotencyService {

    /** Shorter than this and a client retrying after a long outage could be charged twice. */
    static final Duration MIN_TTL = Duration.ofHours(1);

    private final IdempotencyKeyRepository repository;
    private final ObjectMapper objectMapper;
    private final long ttlSeconds;

    @Autowired
    IdempotencyServiceImpl(IdempotencyKeyRepository repository, ObjectMapper objectMapper,
                           @Value("${app.idempotency.ttl:PT24H}") Duration ttl) {
        if (ttl.compareTo(MIN_TTL) < 0) {
            throw new IllegalStateException("app.idempotency.ttl must be at least " + MIN_TTL);
        }
        this.repository = repository;
        this.objectMapper = objectMapper;
        this.ttlSeconds = ttl.toSeconds();
    }

    @Override
    public Optional<StoredResponse> claim(UUID userId, String key, String requestHash) {
        // If another transaction holds an uncommitted row with this key, this waits for it.
        if (repository.insertIfAbsent(userId, key, requestHash, ttlSeconds) == 1) {
            return Optional.empty();
        }

        // READ COMMITTED: this new statement sees the row the other transaction committed.
        Optional<IdempotencyKey> found = repository.findByUserIdAndIdempotencyKey(userId, key);
        if (found.isEmpty()) {
            // The conflicting row was an EXPIRED key deleted by the cleanup job between our INSERT
            // and this SELECT. It is gone now, so claim it as a new key (one retry is enough).
            if (repository.insertIfAbsent(userId, key, requestHash, ttlSeconds) == 1) {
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

    @Override
    public IdempotentResponse execute(UUID userId, String key, String requestHash, int successStatus,
                                      java.util.function.Supplier<Object> action) {
        if (key == null || key.isBlank() || key.length() > 128) {
            throw new com.mockwallet.infrastructure.exception.BusinessException(
                    com.mockwallet.infrastructure.exception.ErrorCode.VALIDATION_ERROR,
                    "X-Idempotency-Key must be 1-128 characters");
        }
        Optional<StoredResponse> stored = claim(userId, key, requestHash);
        if (stored.isPresent()) {
            return new IdempotentResponse(stored.get().status(), stored.get().body(), true);
        }
        com.fasterxml.jackson.databind.JsonNode body = objectMapper.valueToTree(action.get());
        complete(userId, key, null, successStatus, body);
        return new IdempotentResponse(successStatus, body, false);
    }
}
