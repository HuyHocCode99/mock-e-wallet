package com.mockwallet.auth.service;

import com.mockwallet.auth.dto.LoginRequest;
import com.mockwallet.auth.dto.LoginResponse;
import com.mockwallet.auth.entity.User;
import com.mockwallet.auth.entity.UserStatus;
import com.mockwallet.auth.repository.UserRepository;
import com.mockwallet.infrastructure.common.PhoneNumbers;
import com.mockwallet.infrastructure.exception.BusinessException;
import com.mockwallet.infrastructure.exception.ErrorCode;
import com.mockwallet.infrastructure.security.JwtService;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

/**
 * Not @Transactional on purpose: the only DB access is one findByPhone (its own short
 * transaction). BCrypt (~53 ms) then runs WITHOUT holding a pooled DB connection.
 */
@Service
public class LoginService {

    private final UserRepository userRepository;
    private final PasswordEncoder passwordEncoder;
    private final JwtService jwtService;
    private final LoginAttemptGuard attemptGuard;
    private final RefreshTokenService refreshTokens;
    /** Hash of a random secret, same cost as real hashes: compared when the phone is unknown. */
    private final String dummyHash;

    public LoginService(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService,
                        LoginAttemptGuard attemptGuard, RefreshTokenService refreshTokens) {
        this.userRepository = userRepository;
        this.passwordEncoder = passwordEncoder;
        this.jwtService = jwtService;
        this.attemptGuard = attemptGuard;
        this.refreshTokens = refreshTokens;
        this.dummyHash = passwordEncoder.encode(UUID.randomUUID().toString());
    }

    /** @param clientIp the TCP peer address (never X-Forwarded-For, which clients can forge) */
    public LoginResponse login(LoginRequest request, String clientIp) {
        String phone = PhoneNumbers.normalize(request.phone());
        attemptGuard.checkAllowed(phone, clientIp); // 429 before spending BCrypt time
        Optional<User> found = userRepository.findByPhone(phone);

        // Always run exactly one BCrypt comparison, so "unknown phone" and "wrong password"
        // take the same time and return the same error: no account enumeration.
        String hash = found.map(User::getPasswordHash).orElse(dummyHash);
        boolean passwordMatches = passwordEncoder.matches(request.password(), hash);
        if (found.isEmpty() || !passwordMatches) {
            attemptGuard.recordFailure(phone, clientIp); // unknown phones count too: no enumeration
            throw new BusinessException(ErrorCode.INVALID_CREDENTIALS);
        }
        attemptGuard.recordSuccess(phone, clientIp);

        // Status is revealed only to someone who already proved the password.
        User user = found.get();
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new BusinessException(ErrorCode.ACCOUNT_NOT_ACTIVE);
        }

        return tokens(refreshTokens.issueForLogin(user));   // short transaction of its own
    }

    /** Refresh: rotates the refresh token, and the new access token carries the role read from the DB. */
    public LoginResponse refresh(String refreshToken) {
        return tokens(refreshTokens.rotate(refreshToken));
    }

    private LoginResponse tokens(RefreshTokenService.Issued refresh) {
        JwtService.IssuedToken access = jwtService.issue(refresh.userId(), refresh.role());
        long expiresIn = Duration.between(Instant.now(), access.expiresAt()).toSeconds();
        return new LoginResponse(access.token(), "Bearer", expiresIn, access.expiresAt(),
                refresh.rawToken(), refresh.expiresAt());
    }
}
