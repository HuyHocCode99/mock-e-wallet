package com.mockwallet.infrastructure.ratelimit;

import lombok.RequiredArgsConstructor;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;

import java.time.Duration;
import java.util.List;

/**
 * Fixed-window failure counters in Redis. Each operation is ONE Lua script, which Redis
 * runs atomically: no other command can run between the INCR and the PEXPIRE, so a key can
 * never be left without a TTL (which would lock the user out forever).
 * Stores only counters, never money data.
 */
@Component
@RequiredArgsConstructor
public class FailureCounter {

    /**
     * KEYS[1]=counter, ARGV[1]=window ms, ARGV[2]=limit, ARGV[3]=lock ms.
     * First failure opens the window; the failure that reaches the limit restarts the TTL
     * as a full lock period. Returns {count, ttl ms}.
     */
    private static final RedisScript<List> RECORD_FAILURE = RedisScript.of("""
            local c = redis.call('INCR', KEYS[1])
            if c == 1 then redis.call('PEXPIRE', KEYS[1], ARGV[1]) end
            if c == tonumber(ARGV[2]) then redis.call('PEXPIRE', KEYS[1], ARGV[3]) end
            return {c, redis.call('PTTL', KEYS[1])}
            """, List.class);

    /** KEYS[1]=counter, ARGV[1]=limit. Returns remaining lock in ms, or 0 if not locked. */
    private static final RedisScript<Long> LOCKED_FOR = RedisScript.of("""
            local c = tonumber(redis.call('GET', KEYS[1]) or '0')
            if c < tonumber(ARGV[1]) then return 0 end
            local ttl = redis.call('PTTL', KEYS[1])
            if ttl < 1 then return 1 end
            return ttl
            """, Long.class);

    private final StringRedisTemplate redis;

    /** How long the key is still locked (ZERO if the count is below the limit). */
    public Duration lockedFor(String key, int limit) {
        try {
            Long ms = redis.execute(LOCKED_FOR, List.of(key), String.valueOf(limit));
            return ms == null || ms <= 0 ? Duration.ZERO : Duration.ofMillis(ms);
        } catch (DataAccessException e) {
            throw new RateLimiterUnavailableException(e);
        }
    }

    /** Counts one failure. Returns the new count. */
    public long recordFailure(String key, int limit, Duration window, Duration lock) {
        try {
            List<?> result = redis.execute(RECORD_FAILURE, List.of(key),
                    String.valueOf(window.toMillis()), String.valueOf(limit), String.valueOf(lock.toMillis()));
            return result == null || result.isEmpty() ? 0 : ((Number) result.get(0)).longValue();
        } catch (DataAccessException e) {
            throw new RateLimiterUnavailableException(e);
        }
    }

    /** Outcome of {@link #attempt}: count includes this attempt; allowed = count <= limit. */
    public record Attempt(long count, Duration retryAfter, boolean allowed) {
    }

    /**
     * Counts one ATTEMPT before it is checked (Task 20, F2), with the same TTL rules as a failure.
     * Counting first makes the limit hold under concurrency: of N simultaneous guesses only the
     * first {@code limit} get a count <= limit and are checked; the others are refused at once.
     * (Checking first and counting failures afterwards let all N pass a "count < limit" read.)
     * The caller resets the key on success.
     */
    public Attempt attempt(String key, int limit, Duration window, Duration lock) {
        try {
            List<?> result = redis.execute(RECORD_FAILURE, List.of(key),
                    String.valueOf(window.toMillis()), String.valueOf(limit), String.valueOf(lock.toMillis()));
            long count = result == null || result.isEmpty() ? 0 : ((Number) result.get(0)).longValue();
            long ttl = result == null || result.size() < 2 ? 0 : ((Number) result.get(1)).longValue();
            return new Attempt(count, Duration.ofMillis(Math.max(ttl, 1)), count <= limit);
        } catch (DataAccessException e) {
            throw new RateLimiterUnavailableException(e);
        }
    }

    public void reset(String key) {
        try {
            redis.delete(key);
        } catch (DataAccessException e) {
            throw new RateLimiterUnavailableException(e);
        }
    }
}
