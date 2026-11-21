package com.mockwallet.auth.otp;

import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.exception.NotFoundException;
import com.mockwallet.infrastructure.exception.RetryableBusinessException;
import com.mockwallet.infrastructure.ratelimit.FailureCounter;
import com.mockwallet.infrastructure.ratelimit.RateLimiterUnavailableException;
import com.mockwallet.infrastructure.security.SecretKeys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.dao.DataAccessException;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * Mock OTP (step-up authentication for large transfers).
 * <ul>
 *   <li>6 digits from SecureRandom (unpredictable; java.util.Random is not).</li>
 *   <li>Redis stores HMAC(OTP_SECRET, user|purpose|context|code) with a 5 min TTL, never the code:
 *       a plain SHA-256 of 10^6 possible codes would be reversed in milliseconds.</li>
 *   <li>One active code per (user, purpose); a new request replaces it.</li>
 *   <li>Constant-time comparison; 5 wrong codes lock OTP checks for 15 min (FailureCounter, Task 7B)
 *       and discard the pending code.</li>
 *   <li>Consumed atomically (Lua compare-and-set): the hash is replaced by
 *       "used:HMAC(user|purpose|context|idempotency key)", so the code can never be used again, except by
 *       a retry of the very same request: same key AND same receiver/amount. The money transaction can
 *       roll back after this step (FEE_CHANGED, insufficient funds), so the key alone is not enough:
 *       it would let the key be reused for other content without a new code (review F01).</li>
 *   <li>Issuing is rate limited by taking a slot BEFORE generating the code (review F02).</li>
 * </ul>
 * Redis down: fail CLOSED (503). Nothing here runs inside a database transaction.
 */
@Slf4j
@Service
public class OtpService implements OtpVerifier {

    private static final Pattern SIX_DIGITS = Pattern.compile("^\\d{6}$");
    private static final String USED_PREFIX = "used:";
    /** Replace the stored value only if it is still the one we checked (two concurrent uses: one wins). */
    private static final RedisScript<Long> CONSUME = RedisScript.of("""
            if redis.call('GET', KEYS[1]) == ARGV[1] then
              redis.call('SET', KEYS[1], ARGV[2], 'KEEPTTL')
              return 1
            end
            return 0
            """, Long.class);

    private final StringRedisTemplate redis;
    private final FailureCounter counter;
    private final OtpSender sender;
    private final UserRepository userRepository;
    private final OtpProperties props;
    private final byte[] secret;
    private final SecureRandom random = new SecureRandom();

    public OtpService(StringRedisTemplate redis, FailureCounter counter, OtpSender sender,
                      UserRepository userRepository, OtpProperties props) {
        this.redis = redis;
        this.counter = counter;
        this.sender = sender;
        this.userRepository = userRepository;
        this.props = props;
        this.secret = props.secretBytes();
    }

    public record Issued(OtpPurpose purpose, long expiresInSeconds, String sentTo) {
    }

    /** Issues a code bound to (user, purpose, context). The code itself is never returned by the API. */
    public Issued request(UUID userId, OtpPurpose purpose, String context) {
        String phone = userRepository.findById(userId).map(u -> u.getPhone())
                .orElseThrow(() -> new NotFoundException("User not found"));
        try {
            // Requesting a new code must not bypass a lock caused by wrong guesses.
            throwIfLocked(failuresKey(userId), props.maxFailures());
            // Take a slot BEFORE issuing (review F02): "check, then count" let N parallel requests all
            // pass the check; counting first in one Lua call means only max-requests of them get through.
            FailureCounter.Attempt slot = counter.attempt(requestsKey(userId), props.maxRequests(),
                    props.requestWindow(), props.requestWindow());
            if (!slot.allowed()) {
                throw RetryableBusinessException.tooManyAttempts(slot.retryAfter());
            }

            String code = "%06d".formatted(random.nextInt(1_000_000)); // 000000..999999
            redis.opsForValue().set(otpKey(userId, purpose), digest(userId, purpose, context, code), props.ttl());
            sender.send(phone, code, purpose, props.ttl());
        } catch (DataAccessException | RateLimiterUnavailableException e) {
            log.error("OTP store unavailable, failing closed");
            throw RetryableBusinessException.securityCheckUnavailable();
        }
        return new Issued(purpose, props.ttl().toSeconds(), PhoneNumbers.mask(phone));
    }

    @Override
    public boolean transferRequiresOtp(BigDecimal amount) {
        return amount != null && amount.compareTo(props.transferThreshold()) > 0;
    }

    @Override
    public boolean cashOutRequiresOtp(BigDecimal amount) {
        return amount != null && amount.compareTo(props.cashOutThreshold()) > 0;
    }

    @Override
    public void verifyAndConsume(UUID userId, OtpPurpose purpose, String context, String code, String consumerKey) {
        String key = otpKey(userId, purpose);
        String usedMarker = usedMarker(userId, purpose, context, consumerKey);
        try {
            throwIfLocked(failuresKey(userId), props.maxFailures());

            String stored = redis.opsForValue().get(key);
            if (stored == null) {
                throw new BusinessException(ErrorCode.OTP_EXPIRED);
            }
            if (stored.startsWith(USED_PREFIX)) {
                if (SecretKeys.constantTimeEquals(stored, usedMarker)) {
                    return; // same key AND same content: a retry of the request that used this code
                }
                throw new BusinessException(ErrorCode.OTP_ALREADY_USED);
            }

            // Count this guess BEFORE comparing (Task 20, F2): of N parallel guesses only the first
            // max-failures are compared, the rest are refused, so the limit holds under concurrency.
            FailureCounter.Attempt attempt = counter.attempt(failuresKey(userId), props.maxFailures(), props.lock(), props.lock());
            if (!attempt.allowed()) {
                throw RetryableBusinessException.tooManyAttempts(attempt.retryAfter());
            }
            String candidate = code != null && SIX_DIGITS.matcher(code).matches()
                    ? digest(userId, purpose, context, code) : "";
            if (!SecretKeys.constantTimeEquals(candidate, stored)) {
                if (attempt.count() >= props.maxFailures()) {
                    redis.delete(key); // locked out: the pending code is gone, a new one is needed later
                }
                throw new BusinessException(ErrorCode.OTP_INVALID);
            }

            Long swapped = redis.execute(CONSUME, List.of(key), stored, usedMarker);
            if (swapped == null || swapped != 1L) {
                throw new BusinessException(ErrorCode.OTP_ALREADY_USED); // a concurrent request used it first
            }
            counter.reset(failuresKey(userId));
        } catch (DataAccessException | RateLimiterUnavailableException e) {
            log.error("OTP store unavailable, failing closed");
            throw RetryableBusinessException.securityCheckUnavailable();
        }
    }

    private void throwIfLocked(String counterKey, int limit) {
        Duration wait = counter.lockedFor(counterKey, limit);
        if (!wait.isZero()) {
            throw RetryableBusinessException.tooManyAttempts(wait);
        }
    }

    /** Context (receiver + amount) is inside the MAC: a code issued for one transfer fails for another. */
    private String digest(UUID userId, OtpPurpose purpose, String context, String code) {
        return SecretKeys.hmacSha256(secret, userId + "|" + purpose + "|" + context + "|" + code);
    }

    /** Binds the consumed code to the content as well as the key: other content with the same key fails. */
    private String usedMarker(UUID userId, OtpPurpose purpose, String context, String consumerKey) {
        return USED_PREFIX + SecretKeys.hmacSha256(secret,
                "used|" + userId + "|" + purpose + "|" + context + "|" + (consumerKey == null ? "" : consumerKey));
    }

    static String otpKey(UUID userId, OtpPurpose purpose) {
        return "otp:" + purpose + ":" + userId;
    }

    private static String failuresKey(UUID userId) {
        return "rl:otp:" + userId;
    }

    private static String requestsKey(UUID userId) {
        return "rl:otpreq:" + userId;
    }
}
