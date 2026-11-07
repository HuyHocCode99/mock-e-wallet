package com.mockwallet.auth.service;

import com.mockwallet.auth.entity.RefreshToken;
import com.mockwallet.auth.entity.RefreshToken.RevokeReason;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.exception.RefreshTokenRejectedException;
import com.mockwallet.auth.repository.RefreshTokenRepository;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.idempotency.RequestHasher;
import jakarta.persistence.EntityManager;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Refresh tokens with rotation and reuse detection (45-day plan, day 8).
 * <ul>
 *   <li>Token = 256 random bits, Base64url, opaque. Only SHA-256(token) is stored.</li>
 *   <li>refresh: the row is locked (FOR UPDATE); the token is revoked as ROTATED and a new one of the
 *       same family is issued. The role of the new access token is read from the database.</li>
 *   <li>A ROTATED token presented again after reuse-grace = copied token: the family is revoked.</li>
 *   <li>Logout revokes the family; logout-all and an admin lock revoke every token of the user.</li>
 * </ul>
 * Tokens are never logged; log lines carry ids only.
 */
@Slf4j
@Service
@RequiredArgsConstructor
public class RefreshTokenService {

    private static final int TOKEN_BYTES = 32;

    private final RefreshTokenRepository repository;
    private final UserRepository userRepository;
    private final RefreshTokenProperties properties;
    private final EntityManager entityManager;
    private final Clock clock;
    private final SecureRandom random = new SecureRandom();

    /** What the caller turns into a token response. rawToken leaves the server once, in that response. */
    public record Issued(UUID userId, String role, String rawToken, Instant expiresAt) {
    }

    /** A new family, after a successful password login. */
    @Transactional
    public Issued issueForLogin(User user) {
        return create(user, UUID.randomUUID()).issued();
    }

    /**
     * Exchanges a refresh token for a new one. Failures are 401 REFRESH_TOKEN_INVALID / _EXPIRED
     * (log in again) or 403 ACCOUNT_NOT_ACTIVE. The family revocation of a detected reuse must
     * survive the error, hence noRollbackFor.
     */
    @Transactional(noRollbackFor = RefreshTokenRejectedException.class)
    public Issued rotate(String rawToken) {
        RefreshToken current = repository.findByHashForUpdate(hash(rawToken))
                .orElseThrow(() -> new RefreshTokenRejectedException(ErrorCode.REFRESH_TOKEN_INVALID));
        Instant now = clock.instant();

        if (current.isRevoked()) {
            boolean rotatedJustNow = current.getRevokeReason() == RevokeReason.ROTATED
                    && current.getRevokedAt().plus(properties.reuseGrace()).isAfter(now);
            if (current.getRevokeReason() == RevokeReason.ROTATED && !rotatedJustNow) {
                int revoked = repository.revokeFamily(current.getFamilyId(), RevokeReason.REUSE.name());
                log.warn("Refresh token reuse detected: user {} family {} revoked ({} active token(s))",
                        current.getUserId(), current.getFamilyId(), revoked);
            }
            throw new RefreshTokenRejectedException(ErrorCode.REFRESH_TOKEN_INVALID);
        }
        if (!current.getExpiresAt().isAfter(now)) {
            throw new RefreshTokenRejectedException(ErrorCode.REFRESH_TOKEN_EXPIRED);
        }
        User user = userRepository.findById(current.getUserId())
                .orElseThrow(() -> new RefreshTokenRejectedException(ErrorCode.REFRESH_TOKEN_INVALID));
        if (user.getStatus() != UserStatus.ACTIVE) {
            repository.revokeAllOfUser(user.getId(), RevokeReason.ACCOUNT_LOCKED.name());
            throw new RefreshTokenRejectedException(ErrorCode.ACCOUNT_NOT_ACTIVE);
        }

        Created next = create(user, current.getFamilyId());
        current.setRevokedAt(now);
        current.setRevokeReason(RevokeReason.ROTATED);
        current.setReplacedBy(next.id());
        return next.issued();
    }

    /** Logout of this device: the token's family. Unknown or already revoked tokens: nothing to do. */
    @Transactional
    public void logout(String rawToken) {
        repository.findByHashForUpdate(hash(rawToken))
                .ifPresent(t -> repository.revokeFamily(t.getFamilyId(), RevokeReason.LOGOUT.name()));
    }

    /** Logout everywhere: every token of the user. */
    @Transactional
    public int logoutAll(UUID userId) {
        return repository.revokeAllOfUser(userId, RevokeReason.LOGOUT_ALL.name());
    }

    /** Called inside the admin lock transaction: a locked user can no longer refresh. */
    @Transactional(propagation = Propagation.MANDATORY)
    public int revokeAllForLockedUser(UUID userId) {
        return repository.revokeAllOfUser(userId, RevokeReason.ACCOUNT_LOCKED.name());
    }

    private record Created(UUID id, Issued issued) {
    }

    private Created create(User user, UUID familyId) {
        byte[] bytes = new byte[TOKEN_BYTES];
        random.nextBytes(bytes);
        String raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
        Instant expiresAt = clock.instant().plus(properties.ttl());
        UUID id = UUID.randomUUID();
        entityManager.persist(RefreshToken.builder()
                .id(id)
                .userId(user.getId())
                .familyId(familyId)
                .tokenHash(hash(raw))
                .expiresAt(expiresAt)
                .build());
        return new Created(id, new Issued(user.getId(), user.getRole().name(), raw, expiresAt));
    }

    private static String hash(String rawToken) {
        if (rawToken == null || rawToken.isBlank() || rawToken.length() > 100) {
            throw new RefreshTokenRejectedException(ErrorCode.REFRESH_TOKEN_INVALID);
        }
        return RequestHasher.sha256Hex(rawToken);
    }
}
